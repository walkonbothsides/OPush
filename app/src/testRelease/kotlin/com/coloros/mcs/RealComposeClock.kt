package com.coloros.mcs

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** Drive the real toolkit frame clock when a Java/Robolectric fixture mutates a model. */
class RealComposeClock:TestRule {
    private val compose=createEmptyComposeRule()
    override fun apply(base:Statement,description:Description):Statement=compose.apply(base,description)
    fun awaitComposition(){compose.waitForIdle()}
}
