package com.prince.clearit.core.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import com.prince.clearit.domain.model.FileItem
import com.prince.clearit.domain.model.FileKind

/** Photos and videos load a real (downscaled by Coil) thumbnail; other files show their extension. */
@Composable
fun FileThumbnail(item: FileItem, size: Dp? = 56.dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    if (item.kind == FileKind.PHOTO || item.kind == FileKind.VIDEO) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(Uri.parse(item.uri)).size(256).build(),
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = modifier.then(if (size != null) Modifier.size(size) else Modifier).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
        )
    } else {
        Box(modifier.then(if (size != null) Modifier.size(size) else Modifier).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
            Text(item.name.substringAfterLast('.', "").take(4).uppercase(), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
