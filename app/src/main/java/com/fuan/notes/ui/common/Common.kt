package com.fuan.notes.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fuan.notes.core.vault.FileKind
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Article
import com.pico.spatial.ui.design.icons.outlined.Folder
import com.pico.spatial.ui.design.icons.outlined.Grid
import com.pico.spatial.ui.design.icons.outlined.Link
import com.pico.spatial.ui.design.icons.outlined.Picture
import com.pico.spatial.ui.design.icons.outlined.Text

fun FileKind.icon(): ImageVector = when (this) {
    FileKind.NOTE -> PicoIcons.Outlined.Article
    FileKind.CANVAS -> PicoIcons.Outlined.Grid
    FileKind.IMAGE -> PicoIcons.Outlined.Picture
    FileKind.OTHER -> PicoIcons.Outlined.Text
}

val FolderIcon: ImageVector get() = PicoIcons.Outlined.Folder
val LinkIcon: ImageVector get() = PicoIcons.Outlined.Link

/** PICO AlertDialog 的按钮插槽纵向排列子项，用同一个 Row 将双按钮并排。 */
@Composable
internal fun DialogButtonRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** 按最长边不超过 [maxSide] 解码图片（降采样），失败返回 null。 */
suspend fun loadBitmap(file: java.io.File, maxSide: Int): androidx.compose.ui.graphics.ImageBitmap? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
            android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                ?.asImageBitmap()
        }.getOrNull()
    }
