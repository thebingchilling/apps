package app.quartz.bridge

/** What the module reports. [PROTOCOL] rises when Quartz couldn't read the new form. */
class Status(
    private val answers: Map<Check, List<String>>,
    /** The app was updated, but Android still runs the module's old code. */
    val outdated: Boolean = false,
) {
    val active get() = answers.isNotEmpty() && !outdated

    /** Null while the process the check needs hasn't answered. */
    fun missing(check: Check): List<String>? = answers[check]

    fun supports(feature: Feature) =
        Check.entries.filter { it.feature == feature }.all { missing(it)?.isEmpty() == true }

    companion object {
        const val PROTOCOL = 1
    }
}
