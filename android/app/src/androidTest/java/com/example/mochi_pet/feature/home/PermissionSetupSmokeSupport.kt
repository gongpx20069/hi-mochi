package com.example.mochi_pet.feature.home

import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.example.mochi_pet.MainActivity

internal fun AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>.skipPermissionSetupIfShown() {
    waitForIdle()
    val model = runOnIdle { ViewModelProvider(activity)[MochiHomeViewModel::class.java] }
    waitUntil(30_000) { !model.agentSettingsState.value.isLoading && !model.toolsState.value.isLoading }
    waitForIdle()
    if (onAllNodesWithTag("permission-setup").fetchSemanticsNodes().isNotEmpty()) {
        onNodeWithText(localizeUiText("Skip for now")).performClick()
        waitForIdle()
    }
}
