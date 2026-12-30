package io.github.premkumar4701.dailytool.ui.chat.model

import androidx.annotation.StringRes
import io.github.premkumar4701.dailytool.R

enum class ReportReason(@param:StringRes val labelRes: Int) {
    OFFENSIVE(R.string.chat_report_reason_offensive),
    INACCURATE(R.string.chat_report_reason_inaccurate),
    OTHER(R.string.chat_report_reason_other),
}
