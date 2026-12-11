package com.example.recipip

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class LocalRecipeDb(context: Context) :
    SQLiteOpenHelper(context, "recipip_local.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE recipes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                server_id INTEGER,
                user_id INTEGER,
                title TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                ingredients TEXT NOT NULL DEFAULT '',
                steps TEXT NOT NULL,
                image_path TEXT DEFAULT 'placeholder',
                is_synced INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS recipes")
        onCreate(db)
    }

    fun insertRecipe(
        userId: Int?,
        serverId: Long? = null,
        title: String,
        description: String,
        ingredients: String,
        steps: String,
        imagePath: String,
        isSynced: Int
    ): Long {
        val values = ContentValues().apply {
            if (userId != null) {
                put("user_id", userId)
            } else {
                putNull("user_id")
            }
            if (serverId != null && serverId > 0) {
                put("server_id", serverId)
            } else {
                putNull("server_id")
            }
            put("title", title)
            put("description", description)
            put("ingredients", ingredients)
            put("steps", steps)
            put("image_path", imagePath)
            put("is_synced", isSynced)
        }
        return writableDatabase.insert("recipes", null, values)
    }

    fun updateRecipe(
        localId: Long,
        title: String,
        description: String,
        ingredients: String,
        steps: String,
        imagePath: String,
        isSynced: Int
    ) {
        val values = ContentValues().apply {
            put("title", title)
            put("description", description)
            put("ingredients", ingredients)
            put("steps", steps)
            put("image_path", imagePath)
            put("is_synced", isSynced)
        }
        writableDatabase.update("recipes", values, "id = ?", arrayOf(localId.toString()))
    }

    fun getRecipeById(localId: Long): RecipeItem? {
        readableDatabase.rawQuery(
            "SELECT id, server_id, title, description, ingredients, steps, image_path FROM recipes WHERE id = ? LIMIT 1",
            arrayOf(localId.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val serverIdIdx = cursor.getColumnIndexOrThrow("server_id")
                val serverId = if (cursor.isNull(serverIdIdx)) null else cursor.getLong(serverIdIdx)
                return RecipeItem(
                    localId = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                    serverId = serverId,
                    title = cursor.getString(cursor.getColumnIndexOrThrow("title")),
                    description = cursor.getString(cursor.getColumnIndexOrThrow("description")) ?: "",
                    ingredients = cursor.getString(cursor.getColumnIndexOrThrow("ingredients")) ?: "",
                    steps = cursor.getString(cursor.getColumnIndexOrThrow("steps")) ?: "",
                    imagePath = cursor.getString(cursor.getColumnIndexOrThrow("image_path"))
                )
            }
        }
        return null
    }

    fun getRecipesForUser(userId: Int?): List<RecipeItem> {
        val result = mutableListOf<RecipeItem>()
        val db = readableDatabase

        val cursor = if (userId != null) {
            db.rawQuery(
                "SELECT id, server_id, title, description, ingredients, steps, image_path FROM recipes WHERE user_id = ? ORDER BY id DESC",
                arrayOf(userId.toString())
            )
        } else {
            db.rawQuery(
                "SELECT id, server_id, title, description, ingredients, steps, image_path FROM recipes WHERE user_id IS NULL ORDER BY id DESC",
                null
            )
        }

        cursor.use {
            while (it.moveToNext()) {
                val serverIdIdx = it.getColumnIndexOrThrow("server_id")
                val serverId = if (it.isNull(serverIdIdx)) null else it.getLong(serverIdIdx)
                result.add(
                    RecipeItem(
                        localId = it.getLong(it.getColumnIndexOrThrow("id")),
                        serverId = serverId,
                        title = it.getString(it.getColumnIndexOrThrow("title")),
                        description = it.getString(it.getColumnIndexOrThrow("description")) ?: "",
                        ingredients = it.getString(it.getColumnIndexOrThrow("ingredients")) ?: "",
                        steps = it.getString(it.getColumnIndexOrThrow("steps")) ?: "",
                        imagePath = it.getString(it.getColumnIndexOrThrow("image_path"))
                    )
                )
            }
        }
        return result
    }

    fun getGuestRecipes(): List<RecipeItem> {
        return getRecipesForUser(null)
    }

    fun assignGuestRecipeToUser(localId: Long, userId: Int, serverId: Long?) {
        val values = ContentValues().apply {
            put("user_id", userId)
            put("is_synced", 1)
            if (serverId != null && serverId > 0) {
                put("server_id", serverId)
            }
        }
        writableDatabase.update("recipes", values, "id = ?", arrayOf(localId.toString()))
    }

    fun syncServerRecipesForUser(userId: Int, serverRecipes: List<RecipeItem>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existingByServerId = mutableMapOf<Long, Long>()
            db.rawQuery(
                "SELECT id, server_id FROM recipes WHERE user_id = ? AND server_id IS NOT NULL",
                arrayOf(userId.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val localId = cursor.getLong(0)
                    val serverId = cursor.getLong(1)
                    existingByServerId[serverId] = localId
                }
            }

            val returnedServerIds = mutableSetOf<Long>()
            for (remote in serverRecipes) {
                val remoteServerId = remote.serverId ?: continue
                returnedServerIds.add(remoteServerId)

                val existingLocalId = existingByServerId[remoteServerId]
                if (existingLocalId != null) {
                    val values = ContentValues().apply {
                        put("title", remote.title)
                        put("description", remote.description)
                        put("ingredients", remote.ingredients)
                        put("steps", remote.steps)
                        if (!remote.imagePath.isNullOrBlank()) {
                            put("image_path", remote.imagePath)
                        }
                        put("is_synced", 1)
                    }
                    db.update("recipes", values, "id = ?", arrayOf(existingLocalId.toString()))
                } else {
                    val values = ContentValues().apply {
                        put("server_id", remoteServerId)
                        put("user_id", userId)
                        put("title", remote.title)
                        put("description", remote.description)
                        put("ingredients", remote.ingredients)
                        put("steps", remote.steps)
                        put("image_path", remote.imagePath ?: "placeholder")
                        put("is_synced", 1)
                    }
                    db.insert("recipes", null, values)
                }
            }

            db.rawQuery(
                "SELECT id, server_id FROM recipes WHERE user_id = ? AND server_id IS NOT NULL AND is_synced = 1",
                arrayOf(userId.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val localId = cursor.getLong(0)
                    val serverId = cursor.getLong(1)
                    if (!returnedServerIds.contains(serverId)) {
                        db.delete("recipes", "id = ?", arrayOf(localId.toString()))
                    }
                }
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun markSynced(localId: Long, serverId: Long?) {
        val values = ContentValues().apply {
            put("is_synced", 1)
            if (serverId != null && serverId > 0) {
                put("server_id", serverId)
            }
        }
        writableDatabase.update("recipes", values, "id = ?", arrayOf(localId.toString()))
    }

    fun deleteRecipe(localId: Long) {
        writableDatabase.delete("recipes", "id = ?", arrayOf(localId.toString()))
    }

    fun getUnsyncedRecipesForUser(userId: Int): List<RecipeItem> {
        val result = mutableListOf<RecipeItem>()
        readableDatabase.rawQuery(
            "SELECT id, server_id, title, description, ingredients, steps, image_path FROM recipes WHERE user_id = ? AND is_synced = 0 ORDER BY id ASC",
            arrayOf(userId.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val serverIdIdx = cursor.getColumnIndexOrThrow("server_id")
                val serverId = if (cursor.isNull(serverIdIdx)) null else cursor.getLong(serverIdIdx)
                result.add(
                    RecipeItem(
                        localId = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                        serverId = serverId,
                        title = cursor.getString(cursor.getColumnIndexOrThrow("title")),
                        description = cursor.getString(cursor.getColumnIndexOrThrow("description")) ?: "",
                        ingredients = cursor.getString(cursor.getColumnIndexOrThrow("ingredients")) ?: "",
                        steps = cursor.getString(cursor.getColumnIndexOrThrow("steps")) ?: "",
                        imagePath = cursor.getString(cursor.getColumnIndexOrThrow("image_path"))
                    )
                )
            }
        }
        return result
    }

    fun detachUserRecipesToGuest(userId: Int) {
        val values = ContentValues().apply {
            putNull("user_id")
            putNull("server_id")
            put("is_synced", 0)
        }
        writableDatabase.update("recipes", values, "user_id = ?", arrayOf(userId.toString()))
    }

    fun deleteRecipesForUser(userId: Int) {
        writableDatabase.delete("recipes", "user_id = ?", arrayOf(userId.toString()))
    }
}