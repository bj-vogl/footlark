package dev.placeholder.running.permissions

import dev.placeholder.running.permissions.LocationPermissionStep.ApproximateOnly
import dev.placeholder.running.permissions.LocationPermissionStep.DeniedCanAskAgain
import dev.placeholder.running.permissions.LocationPermissionStep.DeniedPermanently
import dev.placeholder.running.permissions.LocationPermissionStep.Explain
import dev.placeholder.running.permissions.LocationPermissionStep.Granted
import org.junit.Assert.assertEquals
import org.junit.Test

class LocationPermissionStepTest {
    private fun step(fine: Boolean = false, coarse: Boolean = false, rationale: Boolean = false, asked: Boolean = false) =
        locationPermissionStep(fine, coarse, rationale, asked)

    @Test
    fun firstLaunchExplainsBeforeAsking() = assertEquals(Explain, step())

    @Test
    fun preciseGrantedShowsMap() = assertEquals(Granted, step(fine = true, coarse = true, asked = true))

    @Test
    fun fineAloneCountsAsGranted() = assertEquals(Granted, step(fine = true))

    @Test
    fun approximateOnlyIsDetected() = assertEquals(ApproximateOnly, step(coarse = true, asked = true))

    @Test
    fun approximateOnlyWinsOverRationale() =
        assertEquals(ApproximateOnly, step(coarse = true, rationale = true, asked = true))

    @Test
    fun deniedOnceCanAskAgain() = assertEquals(DeniedCanAskAgain, step(rationale = true, asked = true))

    @Test
    fun deniedTwiceIsPermanent() = assertEquals(DeniedPermanently, step(rationale = false, asked = true))

    @Test
    fun rationaleWithoutAskingStillExplainsFirst() = assertEquals(Explain, step(rationale = true, asked = false))
}
