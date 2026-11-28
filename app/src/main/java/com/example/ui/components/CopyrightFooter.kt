/*
 * Copyright (c) 2026 Samarth. All rights reserved.
 */
package com.example.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R

@Composable
fun CopyrightFooter(
    modifier: Modifier = Modifier,
) {
    val compiledNotice = BuildConfig.COPYRIGHT_NOTICE.ifBlank {
        stringResource(R.string.copyright_notice)
    }
    Text(
        text = compiledNotice,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .testTag("copyright_footer"),
    )
}
