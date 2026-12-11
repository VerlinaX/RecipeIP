package com.example.recipip

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.example.recipip.databinding.ActivityProfileBinding
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class ProfileActivity : AppCompatActivity() {
    private var _binding: ActivityProfileBinding? = null
    private val binding get() = _binding ?: throw IllegalStateException("Binding for ActivityProfileBinding must not be null")

    private val apiBaseUrl = "http://192.168.0.222:5000"
    private lateinit var localDb: LocalRecipeDb

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme()
        super.onCreate(savedInstanceState)
        _binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyCameraSafeArea()
        updateTheme()

        localDb = LocalRecipeDb(this)
        bindAuthState()

        with(binding) {
            btnBack.setOnClickListener {
                finish()
            }

            btnInfo.setOnClickListener {
                val intent = Intent(this@ProfileActivity, AboutActivity::class.java)
                startActivity(intent)
            }

            btnLight.setOnClickListener {
                selectTheme("light")
            }

            btnDark.setOnClickListener {
                selectTheme("dark")
            }

            btnAuth.setOnClickListener {
                val intent = Intent(this@ProfileActivity, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_OPEN_AUTH, true)
                }
                startActivity(intent)
                finish()
            }

            btnSave.setOnClickListener {
                handleChangePassword()
            }

            btnDelete.setOnClickListener {
                showDeleteConfirmDialog()
            }

            btnExit.setOnClickListener {
                getSharedPreferences("recipip_prefs", MODE_PRIVATE)
                    .edit()
                    .putInt("user_id", -1)
                    .remove("user_login")
                    .apply()

                val intent = Intent(this@ProfileActivity, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                startActivity(intent)
                finish()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        bindAuthState()
    }

    override fun onDestroy() {
        super.onDestroy()
        _binding = null
    }

    private fun bindAuthState() {
        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val userId = prefs.getInt("user_id", -1)
        val login = prefs.getString("user_login", null)
        val isAuthorized = userId > 0 && !login.isNullOrBlank()

        with(binding) {
            layoutProfile.isVisible = isAuthorized
            btnDelete.isVisible = isAuthorized
            btnAuth.isVisible = !isAuthorized

            if (isAuthorized) {
                tvLogin.text = "Логин: $login"
            }
        }
    }

    private fun handleChangePassword() {
        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val userId = prefs.getInt("user_id", -1)
        if (userId <= 0) {
            Toast.makeText(this, "Сначала войдите в профиль", Toast.LENGTH_SHORT).show()
            return
        }

        val oldPassword = binding.etPasswd.text.toString()
        val newPassword = binding.etNewPasswd.text.toString()

        if (oldPassword.isEmpty() || newPassword.isEmpty()) {
            Toast.makeText(this, "Заполните старый и новый пароль", Toast.LENGTH_SHORT).show()
            return
        }

        if (newPassword.length < 6) {
            Toast.makeText(this, "Новый пароль должен быть не менее 6 символов", Toast.LENGTH_SHORT).show()
            return
        }

        val payload = JSONObject().apply {
            put("user_id", userId)
            put("old_password", oldPassword)
            put("new_password", newPassword)
        }.toString()

        sendPostRequest("/change-password", payload) { ok, message ->
            if (ok) {
                binding.etPasswd.text.clear()
                binding.etNewPasswd.text.clear()
                Toast.makeText(this, "Пароль обновлён", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showDeleteConfirmDialog() {
        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val userId = prefs.getInt("user_id", -1)
        if (userId <= 0) return

        val pad = (16 * resources.displayMetrics.density).toInt()
        val checkBox = CheckBox(this).apply {
            text = "Сохранить рецепты локально"
            isChecked = true
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad + (8 * resources.displayMetrics.density).toInt(), pad / 2, pad, 0)
            addView(checkBox)
        }

        AlertDialog.Builder(this)
            .setTitle("Удаление профиля")
            .setMessage("Удалить аккаунт безвозвратно?")
            .setView(container)
            .setPositiveButton("Удалить") { _, _ ->
                val keepRecipesLocally = checkBox.isChecked
                val payload = JSONObject().apply {
                    put("user_id", userId)
                }.toString()

                sendPostRequest("/delete-profile", payload) { ok, message ->
                    if (ok) {
                        if (keepRecipesLocally) {
                            localDb.detachUserRecipesToGuest(userId)
                        } else {
                            localDb.deleteRecipesForUser(userId)
                        }

                        prefs.edit()
                            .putInt("user_id", -2)
                            .remove("user_login")
                            .apply()

                        Toast.makeText(
                            this,
                            if (keepRecipesLocally) {
                                "Профиль удалён, рецепты сохранены локально"
                            } else {
                                "Профиль и рецепты удалены"
                            },
                            Toast.LENGTH_SHORT
                        ).show()

                        val targetActivity = if (keepRecipesLocally) {
                            MenuActivity::class.java
                        } else {
                            prefs.edit().putInt("user_id", -1).apply()
                            MainActivity::class.java
                        }
                        val intent = Intent(this@ProfileActivity, targetActivity).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                        }
                        startActivity(intent)
                        finish()
                    } else {
                        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun sendPostRequest(
        endpoint: String,
        jsonPayload: String,
        onResult: (ok: Boolean, message: String) -> Unit
    ) {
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

                OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                    writer.write(jsonPayload)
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
                val message = json.optString("error", "").ifBlank {
                    json.optString("message", "").ifBlank { "Ошибка сервера ($code)" }
                }

                runOnUiThread {
                    onResult(ok && code in 200..299, message)
                }
            } catch (e: Exception) {
                Log.e("RecipIP_API", "Request $endpoint failed: ${e.message}", e)
                runOnUiThread {
                    onResult(false, "Нет связи с сервером")
                }
            }
        }.start()
    }

    private fun getCurrentTheme(): String {
        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val isSystemDark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val defaultTheme = if (isSystemDark) "dark" else "light"
        return prefs.getString("selected_theme", defaultTheme) ?: defaultTheme
    }

    private fun applyTheme() {
        if (getCurrentTheme() == "dark") {
            setTheme(R.style.Theme_RecipIP_Dark)
        } else {
            setTheme(R.style.Theme_RecipIP_Light)
        }
    }

    private fun selectTheme(theme: String) {
        getSharedPreferences("recipip_prefs", MODE_PRIVATE)
            .edit()
            .putString("selected_theme", theme)
            .apply()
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

    private fun updateTheme() {
        val isDark = getCurrentTheme() == "dark"
        with(binding) {
            if (isDark) {
                btnLight.setBackgroundResource(R.drawable.shape_button_accent)
                btnDark.setBackgroundResource(R.drawable.shape_button)
            } else {
                btnLight.setBackgroundResource(R.drawable.shape_button)
                btnDark.setBackgroundResource(R.drawable.shape_button_accent)
            }
        }
    }
}