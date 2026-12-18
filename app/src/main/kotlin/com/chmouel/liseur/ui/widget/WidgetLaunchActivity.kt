package com.chmouel.liseur.ui.widget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.chmouel.liseur.MainActivity
import com.chmouel.liseur.ui.launch.LaunchRequests
import com.chmouel.liseur.ui.launch.LaunchTarget

/** Private entry point for widget taps and the dynamic listening shortcut. */
class WidgetLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            if (intent.action == LaunchTarget.LISTEN.action) {
                LaunchRequests.shared.shortcut(LaunchTarget.LISTEN)
            } else {
                LaunchRequests.shared.widget(bookUrl = intent.getStringExtra(EXTRA_BOOK))
            }
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
        finish()
    }

    companion object {
        private const val EXTRA_BOOK = "book"

        fun intent(context: Context, bookUrl: String? = null): Intent =
            Intent(context, WidgetLaunchActivity::class.java)
                .putExtra(EXTRA_BOOK, bookUrl)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
