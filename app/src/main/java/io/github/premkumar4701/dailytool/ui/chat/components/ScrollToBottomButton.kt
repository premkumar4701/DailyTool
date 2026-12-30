package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

@Composable
fun ScrollToBottomButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SmallFloatingActionButton(
        onClick = onClick,
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.size(48.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_chat_scroll_bottom),
            contentDescription = stringResource(R.string.chat_scroll_to_bottom_cd),
        )
    }
}

@Preview(name = "ScrollToBottomButton - Light", showBackground = true)
@Preview(name = "ScrollToBottomButton - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ScrollToBottomButtonPreview() {
    DailyToolTheme {
        ScrollToBottomButton(onClick = {})
    }
}
