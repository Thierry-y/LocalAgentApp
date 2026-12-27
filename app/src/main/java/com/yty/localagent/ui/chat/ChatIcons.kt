package com.yty.localagent.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 只为聊天页画几个最常用的图标。项目没有引入 material-icons 依赖，
 * 按仓库约定不因几个按钮新增依赖；路径用最简形状，不追求像素级还原。
 */
object ChatIcons {
    val Send: ImageVector = icon("Send") {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 4f)
            lineTo(20f, 12f)
            lineTo(14f, 12f)
            lineTo(14f, 20f)
            lineTo(10f, 20f)
            lineTo(10f, 12f)
            lineTo(4f, 12f)
            close()
        }
    }

    val Stop: ImageVector = icon("Stop") {
        path(fill = SolidColor(Color.Black)) {
            moveTo(7f, 7f)
            lineTo(17f, 7f)
            lineTo(17f, 17f)
            lineTo(7f, 17f)
            close()
        }
    }

    val Add: ImageVector = icon("Add") {
        path(fill = SolidColor(Color.Black)) {
            moveTo(11f, 5f)
            lineTo(13f, 5f)
            lineTo(13f, 11f)
            lineTo(19f, 11f)
            lineTo(19f, 13f)
            lineTo(13f, 13f)
            lineTo(13f, 19f)
            lineTo(11f, 19f)
            lineTo(11f, 13f)
            lineTo(5f, 13f)
            lineTo(5f, 11f)
            lineTo(11f, 11f)
            close()
        }
    }

    val Menu: ImageVector = icon("Menu") {
        path(fill = SolidColor(Color.Black)) {
            moveTo(3f, 6f)
            lineTo(21f, 6f)
            lineTo(21f, 8f)
            lineTo(3f, 8f)
            close()
            moveTo(3f, 11f)
            lineTo(21f, 11f)
            lineTo(21f, 13f)
            lineTo(3f, 13f)
            close()
            moveTo(3f, 16f)
            lineTo(21f, 16f)
            lineTo(21f, 18f)
            lineTo(3f, 18f)
            close()
        }
    }

    val Image: ImageVector = icon("Image") {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
        ) {
            moveTo(4f, 5f)
            lineTo(20f, 5f)
            lineTo(20f, 19f)
            lineTo(4f, 19f)
            close()
        }
        path(fill = SolidColor(Color.Black)) {
            moveTo(6f, 17f)
            lineTo(10.5f, 11.5f)
            lineTo(13.5f, 15f)
            lineTo(16f, 12f)
            lineTo(19f, 16f)
            lineTo(19f, 18f)
            lineTo(6f, 18f)
            close()
        }
        path(fill = SolidColor(Color.Black)) {
            moveTo(15f, 8.5f)
            lineTo(16.5f, 8.5f)
            lineTo(16.5f, 10f)
            lineTo(15f, 10f)
            close()
        }
    }

    val Close: ImageVector = icon("Close") {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
        ) {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
    }

    val ArrowBack: ImageVector = icon("ArrowBack") {
        path(fill = SolidColor(Color.Black)) {
            moveTo(20f, 11f)
            lineTo(7.83f, 11f)
            lineTo(13.42f, 5.41f)
            lineTo(12f, 4f)
            lineTo(4f, 12f)
            lineTo(12f, 20f)
            lineTo(13.41f, 18.59f)
            lineTo(7.83f, 13f)
            lineTo(20f, 13f)
            close()
        }
    }

    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()
}
