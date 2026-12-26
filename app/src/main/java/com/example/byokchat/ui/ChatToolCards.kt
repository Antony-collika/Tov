package com.example.byokchat.ui

import androidx.compose.runtime.Immutable
import com.example.byokchat.data.MessageEntity

@Immutable
data class ToolResults(val byCallId: Map<String, MessageEntity>)
