package dev.placeholder.running.permissions

/** Which screen the location permission flow shows. */
enum class LocationPermissionStep {
    /** Never asked: explain why the app needs location, then ask. */
    Explain,

    /** The user chose "approximate" (Android 12+): explain why a running route needs precise. */
    ApproximateOnly,

    /** Denied once; Android will still show the dialog again. */
    DeniedCanAskAgain,

    /** Denied twice (or "don't ask again"): only the app's system settings can change it. */
    DeniedPermanently,

    /** Precise location granted: show the map. */
    Granted,
}

/**
 * Pure decision logic, so it can be unit-tested without Android.
 *
 * @param fineGranted ACCESS_FINE_LOCATION is granted
 * @param coarseGranted ACCESS_COARSE_LOCATION is granted
 * @param shouldShowRationale `shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION)`
 * @param askedBefore the app has shown the system dialog at least once on this install
 */
fun locationPermissionStep(
    fineGranted: Boolean,
    coarseGranted: Boolean,
    shouldShowRationale: Boolean,
    askedBefore: Boolean,
): LocationPermissionStep = when {
    fineGranted -> LocationPermissionStep.Granted
    coarseGranted -> LocationPermissionStep.ApproximateOnly
    !askedBefore -> LocationPermissionStep.Explain
    // Android returns false both before the first request and after a permanent denial;
    // askedBefore tells the two apart.
    shouldShowRationale -> LocationPermissionStep.DeniedCanAskAgain
    else -> LocationPermissionStep.DeniedPermanently
}
