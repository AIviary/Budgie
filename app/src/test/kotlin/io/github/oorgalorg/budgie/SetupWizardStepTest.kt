package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupWizardStepTest {

    @Test fun `unknown or null saved step falls back to welcome`() {
        assertEquals(SetupStep.WELCOME, parseSetupStep(null))
        assertEquals(SetupStep.WELCOME, parseSetupStep(""))
        assertEquals(SetupStep.WELCOME, parseSetupStep("REMOVED_STEP"))
    }

    @Test fun `known saved step restores directly`() {
        for (step in SetupStep.entries) {
            assertEquals(step, parseSetupStep(step.name))
        }
    }

    @Test fun `hidden local or cloud step resolves to the matching mode step`() {
        assertEquals(SetupStep.CLOUD, resolveSetupStep(SetupStep.LOCAL_MODEL, useLocal = false))
        assertEquals(SetupStep.LOCAL_MODEL, resolveSetupStep(SetupStep.CLOUD, useLocal = true))
        assertEquals(SetupStep.LOCAL_MODEL, resolveSetupStep(SetupStep.LOCAL_MODEL, useLocal = true))
        assertEquals(SetupStep.CLOUD, resolveSetupStep(SetupStep.CLOUD, useLocal = false))
        assertEquals(SetupStep.CLEANUP, resolveSetupStep(SetupStep.CLEANUP, useLocal = true))
    }

    @Test fun `navigation and step number stay valid after mode changes`() {
        assertEquals(SetupStep.CLEANUP, nextSetupStep(SetupStep.LOCAL_MODEL, useLocal = false))
        assertEquals(SetupStep.MODE, previousSetupStep(SetupStep.LOCAL_MODEL, useLocal = false))
        assertEquals(4, setupStepNumber(SetupStep.LOCAL_MODEL, useLocal = false))

        assertEquals(SetupStep.CLEANUP, nextSetupStep(SetupStep.CLOUD, useLocal = true))
        assertEquals(SetupStep.MODE, previousSetupStep(SetupStep.CLOUD, useLocal = true))
        assertEquals(4, setupStepNumber(SetupStep.CLOUD, useLocal = true))
    }

    @Test fun `boundary steps return null outside range`() {
        assertNull(previousSetupStep(SetupStep.WELCOME, useLocal = true))
        assertNull(nextSetupStep(SetupStep.DONE, useLocal = true))
        assertEquals(1, setupStepNumber(SetupStep.WELCOME, useLocal = true))
        assertEquals(visibleSetupSteps(true).size, setupStepNumber(SetupStep.DONE, useLocal = true))
    }

    @Test fun `cleanup mode change keeps the typed key`() {
        assertEquals("sk-typed", restoredSetupWizardTypedKey(keepTypedKey = true, typedKey = "sk-typed"))
        assertEquals("", restoredSetupWizardTypedKey(keepTypedKey = true, typedKey = null))
        assertEquals("", restoredSetupWizardTypedKey(keepTypedKey = true, typedKey = ""))
    }

    @Test fun `provider change drops the typed key`() {
        assertEquals("", restoredSetupWizardTypedKey(keepTypedKey = false, typedKey = "sk-typed"))
        assertEquals("", restoredSetupWizardTypedKey(keepTypedKey = false, typedKey = null))
    }
}
