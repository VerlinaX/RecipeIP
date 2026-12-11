package com.example.recipip

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.recipip.databinding.ActivityMenuBinding
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class MenuActivity : AppCompatActivity() {
    private var _binding: ActivityMenuBinding? = null
    private val binding get() = _binding ?: throw IllegalStateException("Binding for ActivityMenuBinding must not be null")

    private val apiBaseUrl = "http://192.168.0.222:5000"
    private var appliedTheme: String? = null
    private lateinit var localDb: LocalRecipeDb
    private lateinit var adapter: RecipeAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        val theme = getSelectedTheme()
        appliedTheme = theme
        applyTheme(theme)

        super.onCreate(savedInstanceState)
        _binding = ActivityMenuBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyCameraSafeArea()

        localDb = LocalRecipeDb(this)
        setupRecyclerView()

        with(binding) {
            btnProfile.setOnClickListener {
                val intent = Intent(this@MenuActivity, ProfileActivity::class.java)
                startActivity(intent)
            }

            btnAddRecipe.setOnClickListener {
                val intent = Intent(this@MenuActivity, RecipeActivity::class.java).apply {
                    putExtra(RecipeActivity.EXTRA_MODE, RecipeActivity.MODE_ADD)
                }
                startActivity(intent)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val latestTheme = getSelectedTheme()
        if (appliedTheme != null && appliedTheme != latestTheme) {
            recreate()
            return
        }
        refreshRecipesAndSync()
    }

    private fun setupRecyclerView() {
        adapter = RecipeAdapter(
            items = emptyList(),
            onItemClick = { item ->
                val intent = Intent(this@MenuActivity, RecipeActivity::class.java).apply {
                    putExtra(RecipeActivity.EXTRA_MODE, RecipeActivity.MODE_VIEW)
                    putExtra(RecipeActivity.EXTRA_RECIPE_ID, item.localId)
                }
                startActivity(intent)
            },
            onEditClick = { item ->
                val intent = Intent(this@MenuActivity, RecipeActivity::class.java).apply {
                    putExtra(RecipeActivity.EXTRA_MODE, RecipeActivity.MODE_EDIT)
                    putExtra(RecipeActivity.EXTRA_RECIPE_ID, item.localId)
                }
                startActivity(intent)
            },
            onDeleteClick = { item ->
                confirmDeleteRecipe(item)
            }
        )

        binding.rvRecipes.layoutManager = LinearLayoutManager(this)
        binding.rvRecipes.adapter = adapter
    }

    private fun refreshRecipesAndSync() {
        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val userId = prefs.getInt("user_id", -1)

        if (userId <= 0) {
            adapter.updateItems(localDb.getRecipesForUser(null))
            return
        }

        adapter.updateItems(localDb.getRecipesForUser(userId))

        Thread {
            try {
                val guestRecipes = localDb.getGuestRecipes()
                for (guest in guestRecipes) {
                    val uploadedServerId = uploadRecipeToServer(userId, guest)
                    if (uploadedServerId != null) {
                        localDb.assignGuestRecipeToUser(guest.localId, userId, uploadedServerId)
                    }
                }

                val unsyncedUserRecipes = localDb.getUnsyncedRecipesForUser(userId)
                for (unsynced in unsyncedUserRecipes) {
                    val uploadedServerId = uploadRecipeToServer(userId, unsynced)
                    if (uploadedServerId != null) {
                        localDb.markSynced(unsynced.localId, uploadedServerId)
                    }
                }

                val remoteRecipes = fetchServerRecipes(userId)
                if (remoteRecipes != null) {
                    localDb.syncServerRecipesForUser(userId, remoteRecipes)
                }

                val updatedLocal = localDb.getRecipesForUser(userId)
                runOnUiThread {
                    if (_binding != null) {
                        adapter.updateItems(updatedLocal)
                    }
                }
            } catch (e: Exception) {
                Log.e("RecipIP_Sync", "Sync failed: ${e.message}", e)
            }
        }.start()
    }

    private fun uploadRecipeToServer(userId: Int, item: RecipeItem): Long? {
        val url = URL("$apiBaseUrl/recipes")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 5000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }

        val payload = JSONObject().apply {
            put("user_id", userId)
            put("title", item.title)
            put("description", item.description)
            put("ingredients", item.ingredients)
            put("steps", item.steps)
            put("image_path", item.imagePath ?: "placeholder")
        }.toString()

        OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
            writer.write(payload)
            writer.flush()
        }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.let { BufferedReader(InputStreamReader(it, "UTF-8")).use { r -> r.readText() } } ?: ""
        conn.disconnect()

        if (code !in 200..299 || body.isBlank()) return null
        val json = JSONObject(body)
        if (!json.optBoolean("ok", false)) return null
        val serverId = json.optLong("recipe_id", -1L)
        return if (serverId > 0) serverId else null
    }

    private fun fetchServerRecipes(userId: Int): List<RecipeItem>? {
        val url = URL("$apiBaseUrl/recipes?user_id=$userId")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 5000
        }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.let { BufferedReader(InputStreamReader(it, "UTF-8")).use { r -> r.readText() } } ?: ""
        conn.disconnect()

        if (code !in 200..299 || body.isBlank()) return null
        val root = JSONObject(body)
        if (!root.optBoolean("ok", false)) return null

        val arr: JSONArray = root.optJSONArray("recipes") ?: JSONArray()
        val result = mutableListOf<RecipeItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            result.add(
                RecipeItem(
                    localId = 0L,
                    serverId = obj.optLong("id", -1L).takeIf { it > 0 },
                    title = obj.optString("title", ""),
                    description = obj.optString("description", ""),
                    ingredients = obj.optString("ingredients", ""),
                    steps = obj.optString("steps", ""),
                    imagePath = obj.optString("image_path", "placeholder")
                )
            )
        }
        return result
    }

    private fun confirmDeleteRecipe(item: RecipeItem) {
        val freshItem = localDb.getRecipeById(item.localId) ?: item
        val serverIdToDelete = freshItem.serverId ?: item.serverId

        AlertDialog.Builder(this)
            .setTitle("Удаление рецепта")
            .setMessage("Удалить «${freshItem.title}»?")
            .setPositiveButton("Удалить") { _, _ ->
                localDb.deleteRecipe(freshItem.localId)

                val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
                val userId = prefs.getInt("user_id", -1)

                if (userId > 0 && serverIdToDelete != null) {
                    adapter.updateItems(localDb.getRecipesForUser(userId))
                    Toast.makeText(this, "Рецепт удалён", Toast.LENGTH_SHORT).show()

                    Thread {
                        try {
                            val url = URL("$apiBaseUrl/recipes/$serverIdToDelete")
                            val conn = (url.openConnection() as HttpURLConnection).apply {
                                requestMethod = "DELETE"
                                connectTimeout = 5000
                                readTimeout = 5000
                            }
                            val code = conn.responseCode
                            conn.disconnect()

                            if (code !in 200..299) {
                                Log.w("RecipIP_API", "Server delete returned HTTP $code for id=$serverIdToDelete")
                            }
                        } catch (e: Exception) {
                            Log.e("RecipIP_API", "Delete recipe failed: ${e.message}", e)
                        }
                    }.start()
                } else {
                    val targetUserId = if (userId > 0) userId else null
                    adapter.updateItems(localDb.getRecipesForUser(targetUserId))
                    Toast.makeText(this, "Рецепт удалён", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun getSelectedTheme(): String {
        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val isSystemDark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val defaultTheme = if (isSystemDark) "dark" else "light"
        return prefs.getString("selected_theme", defaultTheme) ?: defaultTheme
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

    private fun applyTheme(theme: String) {
        if (theme == "dark") {
            setTheme(R.style.Theme_RecipIP_Dark)
        } else {
            setTheme(R.style.Theme_RecipIP_Light)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        _binding = null
    }
}