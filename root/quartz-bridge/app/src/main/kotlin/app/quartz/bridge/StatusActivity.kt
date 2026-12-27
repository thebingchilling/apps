package app.quartz.bridge

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

/** Says whether each part is working, and what to do if not. */
class StatusActivity : Activity() {
    private lateinit var text: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (24 * resources.displayMetrics.density).toInt()
        text = TextView(this).apply {
            textSize = 16f
            setPadding(padding, padding, padding, padding)
            setTextIsSelectable(true)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(text)
        })
    }

    override fun onResume() {
        super.onResume()
        text.text = "Checking..."
        thread {
            val report = describe(Ping.ask(applicationContext))
            runOnUiThread { text.text = report }
        }
    }
}

internal fun describe(answers: Answers): String {
    if (answers.isEmpty()) {
        return "Not active.\n\n" +
            "1. Check that Vector 2.1 or newer is running.\n" +
            "2. In Vector, turn on Quartz Bridge and keep its recommended scope.\n" +
            "3. Reopen this page a minute after Android has started.\n\n" +
            "With temporary root, Vector has to load before Android's own services do. " +
            "If it loads later, the module stays off and does nothing."
    }
    return Feature.entries.joinToString("\n\n") { feature ->
        val state = when {
            feature !in answers -> "no answer, not active"
            else -> answers[feature]?.text ?: "updated, restart Android to use the new version"
        }
        "${feature.title}: $state"
    } + "\n\nThere is nothing to set. The hotspot uses the VPN whenever one is on. " +
        "To stop, turn the module off in Vector and restart Android."
}
