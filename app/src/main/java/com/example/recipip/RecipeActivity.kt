package com.example.recipip

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.exifinterface.media.ExifInterface
import com.example.recipip.databinding.ActivityRecipeBinding
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class RecipeActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_RECIPE_ID = "extra_recipe_id"

        const val MODE_ADD = "add"
        const val MODE_EDIT = "edit"
        const val MODE_VIEW = "view"
    }

    private var _binding: ActivityRecipeBinding? = null
    private val binding get() = _binding ?: throw IllegalStateException("Binding for ActivityRecipeBinding must not be null")

    private val apiBaseUrl = "http://192.168.0.222:5000"
    private lateinit var localDb: LocalRecipeDb

    private var currentMode: String = MODE_ADD
    private var currentRecipe: RecipeItem? = null
    private var savedImagePath: String? = null
    private var isSaving = false

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val copiedPath = copyImageToInternalStorage(uri)
            if (copiedPath != null) {
                savedImagePath = copiedPath
                renderPhoto()
            } else {
                Toast.makeText(this, "Не удалось загрузить фото", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme()
        super.onCreate(savedInstanceState)
        _binding = ActivityRecipeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyCameraSafeArea()

        localDb = LocalRecipeDb(this)

        val initialMode = intent.getStringExtra(EXTRA_MODE) ?: MODE_ADD
        val recipeId = intent.getLongExtra(EXTRA_RECIPE_ID, -1L)
        if (recipeId != -1L) {
            currentRecipe = localDb.getRecipeById(recipeId)
        }

        applyMode(initialMode)

        with(binding) {
            btnBack.setOnClickListener {
                finish()
            }

            btnAddEditPhoto.setOnClickListener {
                if (currentMode != MODE_VIEW) {
                    pickImageLauncher.launch("image/*")
                }
            }

            btnDeletePhoto.setOnClickListener {
                if (currentMode != MODE_VIEW) {
                    removeCurrentPhoto()
                }
            }

            btnEditApply.setOnClickListener {
                when (currentMode) {
                    MODE_VIEW -> applyMode(MODE_EDIT)
                    MODE_ADD, MODE_EDIT -> if (!isSaving) saveRecipe()
                }
            }

            btnDelete.setOnClickListener {
                confirmDeleteCurrentRecipe()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        _binding = null
    }

    private fun applyMode(mode: String) {
        currentMode = mode
        val recipe = currentRecipe

        with(binding) {
            when (mode) {
                MODE_VIEW -> {
                    tvHeaderTitle.text = recipe?.title?.ifBlank { getString(R.string.recipeip) }
                        ?: getString(R.string.recipeip)
                    btnDelete.isVisible = recipe != null
                    btnEditApply.isVisible = recipe != null
                    btnEditApply.setImageResource(R.drawable.ic_edit)

                    layoutTitle.isVisible = false
                    etTitle.setText(recipe?.title ?: "")
                    etTitle.isEnabled = false

                    val descText = recipe?.description?.trim().orEmpty()
                    layoutDescription.isVisible = descText.isNotEmpty()
                    etDescription.setText(descText)
                    etDescription.isEnabled = false

                    val ingText = recipe?.ingredients?.trim().orEmpty()
                    layoutIngredients.isVisible = ingText.isNotEmpty()
                    etIngredients.setText(ingText)
                    etIngredients.isEnabled = false

                    layoutSteps.isVisible = true
                    etSteps.setText(recipe?.steps ?: "")
                    etSteps.isEnabled = false

                    btnAddEditPhoto.isVisible = false
                    btnDeletePhoto.isVisible = false
                    savedImagePath = recipe?.imagePath?.takeIf { it.isNotBlank() && it != "placeholder" }
                    renderPhoto(showEditButtons = false)
                }

                MODE_EDIT -> {
                    tvHeaderTitle.text = getString(R.string.recipeip)
                    btnDelete.isVisible = recipe != null
                    btnEditApply.isVisible = true
                    btnEditApply.setImageResource(R.drawable.ic_apply)

                    layoutTitle.isVisible = true
                    etTitle.setText(recipe?.title ?: "")
                    etTitle.isEnabled = true

                    layoutDescription.isVisible = true
                    etDescription.setText(recipe?.description ?: "")
                    etDescription.isEnabled = true

                    layoutIngredients.isVisible = true
                    etIngredients.setText(recipe?.ingredients ?: "")
                    etIngredients.isEnabled = true

                    layoutSteps.isVisible = true
                    etSteps.setText(recipe?.steps ?: "")
                    etSteps.isEnabled = true

                    btnAddEditPhoto.isVisible = true
                    savedImagePath = recipe?.imagePath?.takeIf { it.isNotBlank() && it != "placeholder" }
                    renderPhoto(showEditButtons = true)
                }

                else -> {
                    currentMode = MODE_ADD
                    tvHeaderTitle.text = getString(R.string.recipeip)
                    btnDelete.isVisible = false
                    btnEditApply.isVisible = true
                    btnEditApply.setImageResource(R.drawable.ic_apply)

                    layoutTitle.isVisible = true
                    etTitle.setText("")
                    etTitle.isEnabled = true

                    layoutDescription.isVisible = true
                    etDescription.setText("")
                    etDescription.isEnabled = true

                    layoutIngredients.isVisible = true
                    etIngredients.setText("")
                    etIngredients.isEnabled = true

                    layoutSteps.isVisible = true
                    etSteps.setText("")
                    etSteps.isEnabled = true

                    btnAddEditPhoto.isVisible = true
                    savedImagePath = null
                    renderPhoto(showEditButtons = true)
                }
            }
        }
    }

    private fun renderPhoto(showEditButtons: Boolean = currentMode != MODE_VIEW) {
        val path = savedImagePath
        val file = if (!path.isNullOrBlank()) File(path) else null

        if (file != null && file.exists()) {
            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
            if (bitmap != null) {
                binding.ivPhoto.setImageBitmap(bitmap)
                binding.btnAddEditPhoto.isVisible = showEditButtons
                binding.btnDeletePhoto.isVisible = showEditButtons
                binding.btnAddEditPhoto.setImageResource(R.drawable.ic_edit)
                return
            }
        }

        savedImagePath = null
        binding.ivPhoto.setImageResource(R.drawable.placeholder)
        binding.btnAddEditPhoto.isVisible = showEditButtons
        binding.btnDeletePhoto.isVisible = false
        binding.btnAddEditPhoto.setImageResource(R.drawable.ic_add)
    }

    private fun copyImageToInternalStorage(uri: Uri): String? {
        return try {
            val imagesDir = File(filesDir, "recipe_images").apply {
                if (!exists()) mkdirs()
            }
            val fileName = "recipe_${UUID.randomUUID()}.jpg"
            val destFile = File(imagesDir, fileName)

            val rotationDegrees = getRotationDegrees(uri)
            val originalBitmap = contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input)
            } ?: return null

            val finalBitmap = if (rotationDegrees != 0f) {
                val matrix = Matrix().apply { postRotate(rotationDegrees) }
                Bitmap.createBitmap(
                    originalBitmap,
                    0,
                    0,
                    originalBitmap.width,
                    originalBitmap.height,
                    matrix,
                    true
                ).also {
                    if (it != originalBitmap) {
                        originalBitmap.recycle()
                    }
                }
            } else {
                originalBitmap
            }

            FileOutputStream(destFile).use { output ->
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)
            }
            finalBitmap.recycle()

            destFile.absolutePath
        } catch (e: Exception) {
            Log.e("RecipIP_Photo", "Failed to copy image: ${e.message}", e)
            null
        }
    }

    private fun getRotationDegrees(uri: Uri): Float {
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                val exif = ExifInterface(input)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (e: Exception) {
            Log.w("RecipIP_Photo", "Failed to read EXIF orientation: ${e.message}")
            0f
        }
    }

    private fun removeCurrentPhoto() {
        savedImagePath?.let { path ->
            val file = File(path)
            if (file.exists() && file.absolutePath.startsWith(File(filesDir, "recipe_images").absolutePath)) {
                file.delete()
            }
        }
        savedImagePath = null
        renderPhoto(showEditButtons = true)
    }

    private fun saveRecipe() {
        val title = binding.etTitle.text.toString().trim()
        val description = binding.etDescription.text.toString().trim()
        val ingredients = binding.etIngredients.text.toString().trim()
        val steps = binding.etSteps.text.toString().trim()

        if (title.isEmpty()) {
            Toast.makeText(this, "Введите название рецепта", Toast.LENGTH_SHORT).show()
            return
        }

        if (steps.isEmpty()) {
            Toast.makeText(this, "Введите шаги приготовления", Toast.LENGTH_SHORT).show()
            return
        }

        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val userId = prefs.getInt("user_id", -1)
        val isAuthorized = userId > 0
        val imagePathForDb = savedImagePath ?: "placeholder"
        val existing = currentRecipe

        isSaving = true
        binding.btnEditApply.isEnabled = false

        if (currentMode == MODE_EDIT && existing != null) {
            localDb.updateRecipe(
                localId = existing.localId,
                title = title,
                description = description,
                ingredients = ingredients,
                steps = steps,
                imagePath = imagePathForDb,
                isSynced = 0
            )
            currentRecipe = existing.copy(
                title = title,
                description = description,
                ingredients = ingredients,
                steps = steps,
                imagePath = imagePathForDb
            )

            if (!isAuthorized || existing.serverId == null) {
                isSaving = false
                binding.btnEditApply.isEnabled = true
                Toast.makeText(this, "Изменения сохранены", Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                finish()
                return
            }

            val payload = JSONObject().apply {
                put("user_id", userId)
                put("title", title)
                put("description", description)
                put("ingredients", ingredients)
                put("steps", steps)
                put("image_path", imagePathForDb)
            }.toString()

            Thread {
                try {
                    val url = URL("$apiBaseUrl/recipes/${existing.serverId}")
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "PUT"
                        connectTimeout = 5000
                        readTimeout = 5000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    }
                    OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                        writer.write(payload)
                        writer.flush()
                    }
                    val code = conn.responseCode
                    conn.disconnect()
                    runOnUiThread {
                        isSaving = false
                        binding.btnEditApply.isEnabled = true
                        if (code in 200..299) {
                            localDb.markSynced(existing.localId, existing.serverId)
                            Toast.makeText(this, "Рецепт обновлён", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "Сохранено локально", Toast.LENGTH_SHORT).show()
                        }
                        setResult(RESULT_OK)
                        finish()
                    }
                } catch (e: Exception) {
                    Log.e("RecipIP_API", "Update recipe failed: ${e.message}", e)
                    runOnUiThread {
                        isSaving = false
                        binding.btnEditApply.isEnabled = true
                        Toast.makeText(this, "Нет интернета — сохранено локально", Toast.LENGTH_SHORT).show()
                        setResult(RESULT_OK)
                        finish()
                    }
                }
            }.start()
            return
        }

        if (!isAuthorized) {
            localDb.insertRecipe(
                userId = null,
                title = title,
                description = description,
                ingredients = ingredients,
                steps = steps,
                imagePath = imagePathForDb,
                isSynced = 0
            )
            isSaving = false
            binding.btnEditApply.isEnabled = true
            Toast.makeText(this, "Рецепт сохранён локально", Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
            return
        }

        val localId = localDb.insertRecipe(
            userId = userId,
            title = title,
            description = description,
            ingredients = ingredients,
            steps = steps,
            imagePath = imagePathForDb,
            isSynced = 0
        )

        val payload = JSONObject().apply {
            put("user_id", userId)
            put("title", title)
            put("description", description)
            put("ingredients", ingredients)
            put("steps", steps)
            put("image_path", imagePathForDb)
        }.toString()

        Thread {
            try {
                val url = URL("$apiBaseUrl/recipes")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 5000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }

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
                val ok = json.optBoolean("ok", false) && code in 200..299
                val serverRecipeId = if (json.has("recipe_id")) json.optLong("recipe_id", -1L) else null

                runOnUiThread {
                    isSaving = false
                    binding.btnEditApply.isEnabled = true

                    if (ok) {
                        localDb.markSynced(localId, serverRecipeId)
                        Toast.makeText(this, "Рецепт сохранён", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Сохранено локально", Toast.LENGTH_SHORT).show()
                    }
                    setResult(RESULT_OK)
                    finish()
                }
            } catch (e: Exception) {
                Log.e("RecipIP_API", "Create recipe failed: ${e.message}", e)
                runOnUiThread {
                    isSaving = false
                    binding.btnEditApply.isEnabled = true
                    Toast.makeText(this, "Нет интернета — сохранено локально", Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                    finish()
                }
            }
        }.start()
    }

    private fun confirmDeleteCurrentRecipe() {
        val recipe = currentRecipe ?: return
        AlertDialog.Builder(this)
            .setTitle("Удаление рецепта")
            .setMessage("Удалить «${recipe.title}»?")
            .setPositiveButton("Удалить") { _, _ ->
                localDb.deleteRecipe(recipe.localId)
                val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
                val userId = prefs.getInt("user_id", -1)
                if (userId > 0 && recipe.serverId != null) {
                    Thread {
                        try {
                            val url = URL("$apiBaseUrl/recipes/${recipe.serverId}")
                            val conn = (url.openConnection() as HttpURLConnection).apply {
                                requestMethod = "DELETE"
                                connectTimeout = 5000
                                readTimeout = 5000
                            }
                            conn.responseCode
                            conn.disconnect()
                        } catch (e: Exception) {
                            Log.e("RecipIP_API", "Delete recipe failed: ${e.message}", e)
                        }
                    }.start()
                }
                Toast.makeText(this, "Рецепт удалён", Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                finish()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun applyTheme() {
        val prefs = getSharedPreferences("recipip_prefs", MODE_PRIVATE)
        val isSystemDark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val defaultTheme = if (isSystemDark) "dark" else "light"
        val theme = prefs.getString("selected_theme", defaultTheme)

        if (theme == "dark") {
            setTheme(R.style.Theme_RecipIP_Dark)
        } else {
            setTheme(R.style.Theme_RecipIP_Light)
        }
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
}