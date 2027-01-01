package com.yty.localagent.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 底部导航与返回按钮用的最简单线性图标。项目没有 material-icons 依赖，
 * 按仓库约定不因为几个图标引入新依赖；全部为 24x24 viewport。
 */
object AppIcons {
    val Inbox: ImageVector = icon("Inbox") {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
        ) {
            moveTo(4f, 5f)
            lineTo(20f, 5f)
            lineTo(20f, 17f)
            lineTo(10f, 17f)
            lineTo(6f, 21f)
            lineTo(6f, 17f)
            lineTo(4f, 17f)
            close()
            moveTo(8f, 9f)
            lineTo(16f, 9f)
            moveTo(8f, 13f)
            lineTo(14f, 13f)
        }
    }

    val Chat: ImageVector = icon("Chat") {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
        ) {
            moveTo(4f, 5f)
            lineTo(20f, 5f)
            lineTo(20f, 16f)
            lineTo(10f, 16f)
            lineTo(6f, 20f)
            lineTo(6f, 16f)
            lineTo(4f, 16f)
            close()
        }
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 7.2f)
            lineTo(13.1f, 9.9f)
            lineTo(15.8f, 11f)
            lineTo(13.1f, 12.1f)
            lineTo(12f, 14.8f)
            lineTo(10.9f, 12.1f)
            lineTo(8.2f, 11f)
            lineTo(10.9f, 9.9f)
            close()
        }
    }

    val Mail: ImageVector = icon("Mail") {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
        ) {
            moveTo(3f, 6f)
            lineTo(21f, 6f)
            lineTo(21f, 18f)
            lineTo(3f, 18f)
            close()
            moveTo(3f, 7f)
            lineTo(12f, 13.5f)
            lineTo(21f, 7f)
        }
    }

    val Qq: ImageVector = icon("Qq") {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
        ) {
            moveTo(5f, 8f)
            lineTo(19f, 8f)
            lineTo(19f, 17f)
            lineTo(5f, 17f)
            close()
            moveTo(12f, 8f)
            lineTo(12f, 4.5f)
            moveTo(8f, 12.5f)
            lineTo(8f, 12.5f)
            moveTo(16f, 12.5f)
            lineTo(16f, 12.5f)
            moveTo(9f, 14.5f)
            lineTo(15f, 14.5f)
        }
        path(fill = SolidColor(Color.Black)) {
            moveTo(7.2f, 11f)
            lineTo(9.4f, 11f)
            lineTo(9.4f, 13.2f)
            lineTo(7.2f, 13.2f)
            close()
            moveTo(14.6f, 11f)
            lineTo(16.8f, 11f)
            lineTo(16.8f, 13.2f)
            lineTo(14.6f, 13.2f)
            close()
            moveTo(10.6f, 3f)
            lineTo(13.4f, 3f)
            lineTo(13.4f, 5.8f)
            lineTo(10.6f, 5.8f)
            close()
        }
    }

    val Settings: ImageVector = icon("Settings") {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
        ) {
            moveTo(3f, 6f)
            lineTo(21f, 6f)
            moveTo(3f, 12f)
            lineTo(21f, 12f)
            moveTo(3f, 18f)
            lineTo(21f, 18f)
        }
        path(fill = SolidColor(Color.Black)) {
            moveTo(7f, 4.5f)
            lineTo(9.2f, 4.5f)
            lineTo(9.2f, 7.5f)
            lineTo(7f, 7.5f)
            close()
            moveTo(14.2f, 10.5f)
            lineTo(16.4f, 10.5f)
            lineTo(16.4f, 13.5f)
            lineTo(14.2f, 13.5f)
            close()
            moveTo(9.6f, 16.5f)
            lineTo(11.8f, 16.5f)
            lineTo(11.8f, 19.5f)
            lineTo(9.6f, 19.5f)
            close()
        }
    }

    val Back: ImageVector = icon("Back") {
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
