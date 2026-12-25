package com.lenscraft.ai.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lenscraft.ai.gallery.GalleryManager
import com.lenscraft.ai.gallery.Photo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun GalleryScreen(gallery: GalleryManager, onEdit: (Uri) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val photos by produceState(emptyList<Photo>()) { value = withContext(Dispatchers.IO) { gallery.list() } }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        TextButton(onClick = onClose) { Text("BACK") }
        Text(if (photos.isEmpty()) "No photographs yet." else "Tap a JPEG to open the portrait editor.", Modifier.padding(16.dp))
        LazyVerticalGrid(GridCells.Fixed(3)) {
            items(photos, key = { it.uri.toString() }) { photo ->
                val bitmap by produceState<Bitmap?>(null, photo.uri) {
                    value = withContext(Dispatchers.IO) { gallery.thumbnail(photo) }
                }
                Box(
                    Modifier.aspectRatio(1f).padding(1.dp).background(Color.DarkGray).clickable {
                        if (photo.mimeType == "image/jpeg") onEdit(photo.uri) else open(context, photo)
                    },
                    contentAlignment = Alignment.BottomStart,
                ) {
                    bitmap?.let {
                        Image(it.asImageBitmap(), photo.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Text(
                        "SHARE " + photo.name.substringAfterLast('.').uppercase(),
                        Modifier.background(Color(0xAA000000)).clickable { share(context, photo) }.padding(6.dp),
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

private fun open(context: Context, photo: Photo) {
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(photo.uri, photo.mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(view) }
}

private fun share(context: Context, photo: Photo) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(photo.mimeType)
        .putExtra(Intent.EXTRA_STREAM, photo.uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Export photograph"))
}
