package io.github.samfox84.slimfin

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView

class LoginActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var polling: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Jf.init(this)
        setContentView(R.layout.activity_login)
        val server = findViewById<EditText>(R.id.server)
        val user = findViewById<EditText>(R.id.user)
        val pass = findViewById<EditText>(R.id.pass)
        val error = findViewById<TextView>(R.id.error)
        val code = findViewById<TextView>(R.id.code)
        if (Jf.server.isNotEmpty()) server.setText(Jf.server)

        findViewById<View>(R.id.signin).setOnClickListener {
            error.text = "Signing in..."
            val address = server.text.toString()
            background({ Jf.login(address, user.text.toString().trim(), pass.text.toString()) }) { r ->
                r.onSuccess { done() }.onFailure {
                    error.text = if (it.message == "HTTP 401") "Wrong username or password."
                                 else "Can't reach $address (${it.message})"
                }
            }
        }

        findViewById<View>(R.id.quick).setOnClickListener {
            error.text = ""
            val address = server.text.toString()
            background({ Jf.quickConnectStart(address) }) { r ->
                r.onSuccess { (c, secret) ->
                    code.visibility = View.VISIBLE
                    code.text = "Your code:  $c\n\nOn your phone or computer, open Jellyfin → your profile → Quick Connect, and enter this code."
                    poll(address, secret)
                }.onFailure {
                    error.text = if (it.message == "HTTP 401" || it.message == "HTTP 403")
                        "Quick Connect is turned off on the server (Dashboard → General → Enable Quick Connect)."
                        else "Can't reach $address (${it.message})"
                }
            }
        }
        findViewById<View>(R.id.quick).requestFocus()
    }

    private fun poll(address: String, secret: String) {
        polling?.let(handler::removeCallbacks)
        val r = object : Runnable {
            override fun run() {
                background({ Jf.quickConnectPoll(address, secret) }) { res ->
                    if (res.getOrNull() == true) done() else handler.postDelayed(this, 3000)
                }
            }
        }
        polling = r
        handler.postDelayed(r, 3000)
    }

    private fun done() {
        polling?.let(handler::removeCallbacks)
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    override fun onDestroy() {
        polling?.let(handler::removeCallbacks)
        super.onDestroy()
    }
}
