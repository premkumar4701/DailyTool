package io.github.premkumar4701.dailytool.ui.spikelab

/**
 * Available hardware validation tabs in the Phase 0 Spike Lab screen.
 */
enum class SpikeTab(val label: String) {
    COMMAND("Command"),
    MLKIT_OCR("Spike A: ML Kit"),
    OPENCV_INPAINT("Spike B: OpenCV"),
    PDFIUM("Spike C2: PDFium"),
    SPIKE_1("Spike 1: SAF + Bench"),
    SPIKE_2("Spike 2: PAD mmap"),
    SPIKE_3("Spike 3: Passport"),
    SPIKE_4("Spike 4: FTS5"),
    SPIKE_5("Spike 5: SLM Gate")
}
