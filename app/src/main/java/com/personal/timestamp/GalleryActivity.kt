package com.personal.timestamp

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class GalleryActivity : AppCompatActivity() {

    private val executor = Executors.newFixedThreadPool(3)
    private lateinit var recycler: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        recycler = findViewById(R.id.recycler)
        recycler.layoutManager = GridLayoutManager(this, 3)
    }

    override fun onResume() {
        super.onResume()
        executor.execute {
            val items = try { PhotoStore.list(this) } catch (e: Exception) { emptyList<Uri>() }
            runOnUiThread {
                findViewById<TextView>(R.id.count).text = "${items.size} صورة"
                findViewById<View>(R.id.empty).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                recycler.adapter = PhotoAdapter(items)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }

    private class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val img: ImageView = v.findViewById(R.id.img)
    }

    private inner class PhotoAdapter(val items: List<Uri>) : RecyclerView.Adapter<Holder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_photo, parent, false))

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val uri = items[position]
            holder.img.setImageDrawable(null)
            holder.img.tag = uri
            executor.execute {
                val bmp = try {
                    contentResolver.loadThumbnail(uri, Size(320, 320), null)
                } catch (e: Exception) {
                    null
                }
                runOnUiThread { if (holder.img.tag == uri && bmp != null) holder.img.setImageBitmap(bmp) }
            }
            holder.itemView.setOnClickListener {
                val view = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "image/jpeg")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    startActivity(view)
                } catch (e: Exception) {
                    Toast.makeText(this@GalleryActivity, "ما أكو تطبيق لعرض الصور", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
