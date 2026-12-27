package app.quartz.bridge

/** What the module reports. [PROTOCOL] rises when Quartz couldn't read the new form. */
class Status(private val answers: Map<Check, List<String>>) {
    val active get() = answers.isNotEmpty()

    /** Null while the process the check needs hasn't answered. */
    fun missing(check: Check): List<String>? = answers[check]

    fun supports(feature: Feature) =
        Check.entries.filter { it.feature == feature }.all { missing(it)?.isEmpty() == true }

    companion object {
        const val PROTOCOL = 1
    }
}
