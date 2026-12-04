package com.delamain.ops

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** The browser sends you here after signing in to a connector; swaps the code for a token, then returns to Del. */
class OAuthCallbackActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }
        lifecycleScope.launch {
            val result = (application as DelamainApp).connectors.finishOAuth(uri)
            Toast.makeText(
                this@OAuthCallbackActivity,
                result.fold({ "$it connected ✓" }, { it.message ?: "Sign-in failed." }),
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(this@OAuthCallbackActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
    }
}
