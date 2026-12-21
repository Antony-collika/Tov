package com.example.byokchat.ui

import org.junit.Assert.assertFalse
import org.junit.Test

class AgentPromptDialogTest {
    @Test
    fun `agent prompts are answered by button only`() {
        assertFalse(AgentPromptDialogProperties.dismissOnBackPress)
        assertFalse(AgentPromptDialogProperties.dismissOnClickOutside)
    }
}
