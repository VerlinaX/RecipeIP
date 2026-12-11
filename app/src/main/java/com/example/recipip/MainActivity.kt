package com.example.recipip

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.recipip.databinding.ActivityAuthBinding
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_OPEN_AUTH = "extra_open_auth"
    }

    private var _binding: ActivityAuthBinding? = null
    private val binding get() = _binding ?: throw IllegalStateException("Binding for ActivityAuthBinding must not be null")

    private var isRegistrationMode = false
    private var isPasswordVisible = false

    private val apiBaseUrl = "http://192.168.0.222:5000"

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme()
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val forceOpenAuth = intent.getBooleanExtra(EXTRA_OPEN_AUTH, false)
        if (!forceOpenAuth && prefs.getInt("user_id", -1) != -1) {
            startActivity(Intent(this@MainActivity, MenuActivity::class.java))
            finish()
            return
        }

        _binding = ActivityAuthBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyCameraSafeArea()

        with(binding) {
            btnTheme.setOnClickListener {
                toggleTheme()
            }

            btnLogin.setOnClickListener {
                updateAuthMode(false)
            }
            btnCreate.setOnClickListener {
                updateAuthMode(true)
            }

            btnTogglePasswd.setOnClickListener {
                updateVisibility()
            }

            btnSkip.setOnClickListener {
                prefs.edit()
                    .putInt("user_id", -2)
                    .remove("user_login")
                    .apply()

                startActivity(Intent(this@MainActivity, MenuActivity::class.java))
                finish()
            }

            btnAuth.setOnClickListener {
                handleAuthClick()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        _binding = null
    }

    private fun applyTheme() {
        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val isSystemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val defaultTheme = if (isSystemDark) "dark" else "light"
        val theme = prefs.getString("selected_theme", defaultTheme)

        if (theme == "dark") {
            setTheme(R.style.Theme_RecipIP_Dark)
        } else {
            setTheme(R.style.Theme_RecipIP_Light)
        }
    }

    private fun toggleTheme() {
        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val isSystemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val defaultTheme = if (isSystemDark) "dark" else "light"
        val currentTheme = prefs.getString("selected_theme", defaultTheme)

        val nextTheme = if (currentTheme == "dark") "light" else "dark"
        prefs.edit().putString("selected_theme", nextTheme).apply()
        recreate()
    }

    private fun applyCameraSafeArea() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun updateAuthMode(isRegister: Boolean) {
        with(binding) {
            if (isRegister) {
                btnLogin.background = getDrawable(R.drawable.shape_button_accent)
                btnCreate.background = getDrawable(R.drawable.shape_button)
                etLogin.hint = getString(R.string.hintCreate)
                etPasswd.hint = getString(R.string.hintCreatePasswd)
                btnAuth.text = getString(R.string.create)
            } else {
                btnLogin.background = getDrawable(R.drawable.shape_button)
                btnCreate.background = getDrawable(R.drawable.shape_button_accent)
                etLogin.hint = getString(R.string.hintLogin)
                etPasswd.hint = getString(R.string.hintPasswd)
                btnAuth.text = getString(R.string.login)
            }
        }
        isRegistrationMode = isRegister
    }

    private fun updateVisibility() {
        if (isPasswordVisible) {
            with(binding) {
                etPasswd.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                btnTogglePasswd.setImageResource(R.drawable.ic_eye_open)
            }
            isPasswordVisible = false
        } else {
            with(binding) {
                etPasswd.inputType =
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                btnTogglePasswd.setImageResource(R.drawable.ic_eye_close)
            }
            isPasswordVisible = true
        }
    }

    private fun handleAuthClick() {
        val login = binding.etLogin.text.toString().trim()
        val password = binding.etPasswd.text.toString()

        if (login.isEmpty() || password.isEmpty()) {
            Toast.makeText(this, "Заполните логин и пароль", Toast.LENGTH_SHORT).show()
            return
        }

        if (password.length < 6) {
            Toast.makeText(this, "Пароль должен быть не менее 6 символов", Toast.LENGTH_SHORT).show()
            return
        }

        val endpoint = if (isRegistrationMode) "/register" else "/login"

        Thread {
            try {
                val url = URL("$apiBaseUrl$endpoint")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 5000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }

                val payload = JSONObject().apply {
                    put("login", login)
                    put("password", password)
                }.toString()

                OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                    writer.write(payload)
                    writer.flush()
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val responseText = stream?.let { input ->
                    BufferedReader(InputStreamReader(input, "UTF-8")).use { it.readText() }
                } ?: ""

                conn.disconnect()

                val json = if (responseText.isNotBlank()) JSONObject(responseText) else JSONObject()
                val ok = json.optBoolean("ok", false)
                val errorMsg = json.optString("error", "").ifBlank { "Ошибка сервера ($code)" }
                val userId = json.optInt("user_id", -1)

                runOnUiThread {
                    if (ok && code in 200..299) {
                        getSharedPreferences("recipip_prefs", MODE_PRIVATE)
                            .edit()
                            .putInt("user_id", userId)
                            .putString("user_login", login)
                            .apply()

                        startActivity(Intent(this@MainActivity, MenuActivity::class.java))
                        finish()
                    } else {
                        Toast.makeText(this, errorMsg, Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                Log.e("RecipIP_API", "Auth request failed: ${e.message}", e)
                runOnUiThread {
                    Toast.makeText(this, "Нет связи с сервером", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }
}