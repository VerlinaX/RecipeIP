package com.example.recipip

import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.recipip.databinding.ItemRecipeBinding
import java.io.File

data class RecipeItem(
    val localId: Long,
    val serverId: Long?,
    val title: String,
    val description: String,
    val ingredients: String,
    val steps: String,
    val imagePath: String?
)

class RecipeAdapter(
    private var items: List<RecipeItem>,
    private val onItemClick: (RecipeItem) -> Unit,
    private val onEditClick: (RecipeItem) -> Unit,
    private val onDeleteClick: (RecipeItem) -> Unit
) : RecyclerView.Adapter<RecipeAdapter.RecipeViewHolder>() {

    inner class RecipeViewHolder(val binding: ItemRecipeBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecipeViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val binding = ItemRecipeBinding.inflate(inflater, parent, false)
        return RecipeViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RecipeViewHolder, position: Int) {
        val item = items[position]
        with(holder.binding) {
            tvTitle.text = item.title
            tvDescription.text = item.description.ifBlank { "Без описания" }

            val file = item.imagePath
                ?.takeIf { it.isNotBlank() && it != "placeholder" }
                ?.let { File(it) }

            if (file != null && file.exists()) {
                val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                if (bitmap != null) {
                    ivRecipePhoto.setImageBitmap(bitmap)
                } else {
                    ivRecipePhoto.setImageResource(R.drawable.placeholder)
                }
            } else {
                ivRecipePhoto.setImageResource(R.drawable.placeholder)
            }

            root.setOnClickListener { onItemClick(item) }
            btnEdit.setOnClickListener { onEditClick(item) }
            btnDelete.setOnClickListener { onDeleteClick(item) }
        }
    }

    override fun getItemCount(): Int = items.size

    fun updateItems(newItems: List<RecipeItem>) {
        items = newItems
        notifyDataSetChanged()
    }
}