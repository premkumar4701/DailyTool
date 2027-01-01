package io.github.premkumar4701.dailytool.engine.llm

import android.util.Log
import com.arm.aichat.ContextFullException
import io.github.premkumar4701.dailytool.engine.llm.model.LlmChatTurnMeta
import io.github.premkumar4701.dailytool.engine.llm.model.LlmState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Stateful in-memory multi-turn chat session layered directly over [LlmEngine].
 *
 * Privacy:
 * - History lives only in RAM for the session and is wiped on [reset].
 * - Never writes prompts/replies to disk or logs prompt/reply content (only numeric timings).
 */
class LlmChatSession(
    private val engine: LlmEngine,
    private val modelPathProvider: () -> String?,
    private val config: LlmChatConfig = LlmChatConfig(),
    private val systemPromptProvider: () -> String = {
        ChatSystemPromptBuilder.build()
    },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) : ChatSession {

    private val prepareMutex = Mutex()
    private var activeSystemPrompt: String? = null
    private var activeReplyLanguage: String? = null
    private var turnCount: Int = 0
    private var lastWasTruncated: Boolean = false
    private val stopRequested = AtomicBoolean(false)

    private val _lastTurnStats = MutableStateFlow<ChatTurnStats?>(null)
    override val lastTurnStats: StateFlow<ChatTurnStats?> = _lastTurnStats.asStateFlow()

    private val _isLoadingModel = MutableStateFlow(false)
    override val isLoadingModel: StateFlow<Boolean> = _isLoadingModel.asStateFlow()

    override val isModelLoaded: Boolean
        get() = engine.state.value is LlmState.Ready

    override val canContinue: Boolean
        get() = lastWasTruncated

    override fun start(systemPrompt: String) {
        activeSystemPrompt = systemPrompt
        activeReplyLanguage = null
        turnCount = 0
        lastWasTruncated = false
        _lastTurnStats.value = null
    }

    /**
     * Stores a per-conversation reply-language hint that travels inside each user turn
     * instead of rewriting the system prompt, preserving the KV cache and chat memory.
     */
    override fun setReplyLanguage(language: String?) {
        activeReplyLanguage = language?.trim()?.takeIf { it.isNotEmpty() }
    }

    override suspend fun preload(): Result<Unit> = runCatching {
        ensureReadyAndPrepared()
    }

    override fun send(userMessage: String): Flow<String> = flow {
        val text = userMessage.trim()
        require(text.isNotEmpty()) { "Message cannot be empty." }
        stopRequested.set(false)
        lastWasTruncated = false

        ensureReadyAndPrepared()

        val turnNumber = ++turnCount
        val effectiveUserText = activeReplyLanguage?.let { lang ->
            "[Please reply in $lang.]\n$text"
        } ?: text
        val params = config.toGenerateParams(activeSystemPrompt)
        val startedAt = clockMs()
        var firstTokenAt: Long? = null
        var emittedChunks = 0
        var stopReason = ChatStopReason.END_OF_TURN
        var contextShifted = false

        try {
            engine.sendChatTurn(effectiveUserText, params).collect { token ->
                if (stopRequested.get()) {
                    stopReason = ChatStopReason.STOPPED
                    throw CancellationException("Stopped by user")
                }
                if (firstTokenAt == null && token.isNotEmpty()) {
                    firstTokenAt = clockMs()
                }
                if (token.isNotEmpty()) {
                    emittedChunks++
                    emit(token)
                }
            }
            val meta = engine.getLastChatTurnMeta()
            contextShifted = meta.contextShifted
            stopReason = when {
                stopRequested.get() -> ChatStopReason.STOPPED
                meta.stopReasonCode == LlmChatTurnMeta.STOP_MAX_TOKENS -> ChatStopReason.MAX_TOKENS
                meta.stopReasonCode == LlmChatTurnMeta.STOP_CONTEXT_FULL -> ChatStopReason.CONTEXT_FULL
                meta.stopReasonCode == LlmChatTurnMeta.STOP_ERROR -> ChatStopReason.ERROR
                else -> ChatStopReason.END_OF_TURN
            }
            lastWasTruncated = stopReason == ChatStopReason.MAX_TOKENS
            recordStats(
                turnNumber = turnNumber,
                startedAt = startedAt,
                firstTokenAt = firstTokenAt,
                emittedChunks = emittedChunks,
                meta = meta,
                stopReason = stopReason,
                contextShifted = contextShifted,
            )
            if (stopReason == ChatStopReason.CONTEXT_FULL) {
                throw ContextFullException(CONTEXT_FULL_MESSAGE)
            }
        } catch (e: ContextFullException) {
            lastWasTruncated = false
            val meta = engine.getLastChatTurnMeta()
            recordStats(
                turnNumber = turnNumber,
                startedAt = startedAt,
                firstTokenAt = firstTokenAt,
                emittedChunks = emittedChunks,
                meta = meta,
                stopReason = ChatStopReason.CONTEXT_FULL,
                contextShifted = meta.contextShifted,
            )
            throw ContextFullException(CONTEXT_FULL_MESSAGE)
        } catch (e: CancellationException) {
            val meta = engine.getLastChatTurnMeta()
            recordStats(
                turnNumber = turnNumber,
                startedAt = startedAt,
                firstTokenAt = firstTokenAt,
                emittedChunks = emittedChunks,
                meta = meta,
                stopReason = ChatStopReason.STOPPED,
                contextShifted = meta.contextShifted,
            )
            throw e
        } catch (t: Throwable) {
            val meta = engine.getLastChatTurnMeta()
            recordStats(
                turnNumber = turnNumber,
                startedAt = startedAt,
                firstTokenAt = firstTokenAt,
                emittedChunks = emittedChunks,
                meta = meta,
                stopReason = ChatStopReason.ERROR,
                contextShifted = meta.contextShifted,
            )
            throw t
        }
    }

    override fun continueGeneration(): Flow<String> = flow {
        check(lastWasTruncated) { "No truncated reply to continue." }
        stopRequested.set(false)
        lastWasTruncated = false

        val startedAt = clockMs()
        var firstTokenAt: Long? = null
        var emittedChunks = 0
        var stopReason = ChatStopReason.END_OF_TURN

        try {
            engine.continueChatTurn(config.maxTokensPerReply).collect { token ->
                if (stopRequested.get()) {
                    stopReason = ChatStopReason.STOPPED
                    throw CancellationException("Stopped by user")
                }
                if (firstTokenAt == null && token.isNotEmpty()) {
                    firstTokenAt = clockMs()
                }
                if (token.isNotEmpty()) {
                    emittedChunks++
                    emit(token)
                }
            }
            val meta = engine.getLastChatTurnMeta()
            stopReason = when {
                stopRequested.get() -> ChatStopReason.STOPPED
                meta.stopReasonCode == LlmChatTurnMeta.STOP_MAX_TOKENS -> ChatStopReason.MAX_TOKENS
                meta.stopReasonCode == LlmChatTurnMeta.STOP_CONTEXT_FULL -> ChatStopReason.CONTEXT_FULL
                meta.stopReasonCode == LlmChatTurnMeta.STOP_ERROR -> ChatStopReason.ERROR
                else -> ChatStopReason.END_OF_TURN
            }
            lastWasTruncated = stopReason == ChatStopReason.MAX_TOKENS
            recordStats(
                turnNumber = turnCount,
                startedAt = startedAt,
                firstTokenAt = firstTokenAt,
                emittedChunks = emittedChunks,
                meta = meta,
                stopReason = stopReason,
                contextShifted = meta.contextShifted,
            )
            if (stopReason == ChatStopReason.CONTEXT_FULL) {
                throw ContextFullException(CONTEXT_FULL_MESSAGE)
            }
        } catch (e: CancellationException) {
            val meta = engine.getLastChatTurnMeta()
            recordStats(
                turnNumber = turnCount,
                startedAt = startedAt,
                firstTokenAt = firstTokenAt,
                emittedChunks = emittedChunks,
                meta = meta,
                stopReason = ChatStopReason.STOPPED,
                contextShifted = meta.contextShifted,
            )
            throw e
        }
    }

    override fun stop() {
        stopRequested.set(true)
        engine.cancelActiveGeneration()
    }

    override suspend fun reset() {
        stopRequested.set(true)
        engine.cancelActiveGeneration()
        prepareMutex.withLock {
            engine.resetChatSession()
            activeSystemPrompt = null
            activeReplyLanguage = null
            turnCount = 0
            lastWasTruncated = false
            _lastTurnStats.value = null
        }
    }

    private suspend fun ensureReadyAndPrepared() = prepareMutex.withLock {
        val currentState = engine.state.value
        if (currentState !is LlmState.Ready) {
            val modelPath = modelPathProvider()
                ?: throw FileNotFoundException("AI model is not installed yet.")
            _isLoadingModel.value = true
            try {
                engine.load(modelPath).getOrThrow()
            } finally {
                _isLoadingModel.value = false
            }
        }
        val sysPrompt = activeSystemPrompt ?: systemPromptProvider().also {
            activeSystemPrompt = it
        }
        // prepareChatSession is idempotent when the chat KV cache is already active;
        // calling it ensures recovery if a document summary cleared the context.
        engine.prepareChatSession(sysPrompt, config.toGenerateParams(sysPrompt))
    }

    private fun recordStats(
        turnNumber: Int,
        startedAt: Long,
        firstTokenAt: Long?,
        emittedChunks: Int,
        meta: LlmChatTurnMeta,
        stopReason: ChatStopReason,
        contextShifted: Boolean,
    ) {
        val totalMs = (clockMs() - startedAt).coerceAtLeast(0L)
        val firstTokenMs = firstTokenAt?.let { (it - startedAt).coerceAtLeast(0L) } ?: totalMs
        val genCount = if (meta.generatedTokens > 0) meta.generatedTokens else emittedChunks
        val decodeMs = (totalMs - firstTokenMs).coerceAtLeast(1L)
        val tps = if (genCount > 0) (genCount * 1000f) / decodeMs.toFloat() else 0f
        val stats = ChatTurnStats(
            turnNumber = turnNumber,
            prefillMs = meta.prefillMs,
            firstTokenMs = firstTokenMs,
            totalMs = totalMs,
            generatedTokens = genCount,
            tokensPerSecond = tps,
            stopReason = stopReason,
            contextShifted = contextShifted,
            contextPositionsUsed = meta.currentPositionsUsed,
            contextCapacity = meta.contextCapacity,
        )
        _lastTurnStats.value = stats
        // Privacy: log ONLY numeric performance metadata, never prompt or reply content.
        runCatching {
            Log.i(
                TAG,
                "turn=$turnNumber prefillMs=${stats.prefillMs} ttftMs=${stats.firstTokenMs} " +
                    "genTokens=${stats.generatedTokens} tps=${"%.2f".format(stats.tokensPerSecond)} " +
                    "stop=${stats.stopReason} shifted=${stats.contextShifted} " +
                    "ctx=${stats.contextPositionsUsed}/${stats.contextCapacity}"
            )
        }
    }

    companion object {
        private const val TAG = "LlmChatSession"
        const val CONTEXT_FULL_MESSAGE = "This chat is getting long - start a new one"
    }
}
