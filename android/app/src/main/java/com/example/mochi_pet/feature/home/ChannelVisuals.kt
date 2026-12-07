package com.example.mochi_pet.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.channels.ChannelKind

private fun channelOutline(name: String, path: String, dots: String? = null): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        if (dots != null) addPath(addPathNodes(dots), stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.5f, strokeLineCap = StrokeCap.Round)
    }.build()

internal object ChannelIcons {
    val WeChat = channelOutline("WeChat",
        "M14 12c0-3.3-2.8-6-6-6S2 8.7 2 12c0 1.5.7 3 2 4l-.5 3 3-1.3H8" +
            "M22 15c0-3-2.7-5-6-5s-6 2-6 5 2.7 5 6 5h1l3 1-1-2c2-1 3-2 3-4Z",
        "M6 11h.1M10 11h.1M14 15h.1M18 15h.1")
    val Feishu = channelOutline("Feishu", "m3 6 9 7 9-9-5 15-6-3-4 4 1-7-4-7Zm4 7h5")
    val DingTalk = channelOutline("DingTalk", "m5 5 15 3-8 5 5 1-7 8 2-7-6-4h7L5 5Z")
    val History = channelOutline("ChannelHistory", "M3 11a9 9 0 1 1 2.5 7M3 5v6h6M12 7v5l3 2")
    val Add = channelOutline("AddChannel", "M12 5v14M5 12h14")
    val More = channelOutline("ManageChannel", "", "M5 12h.01M12 12h.01M19 12h.01")
    val Back = channelOutline("ChannelBack", "m14 5-7 7 7 7")
    val Close = channelOutline("ChannelClose", "m6 6 12 12M18 6 6 18")
}

internal fun channelPlatformDetail(kind: ChannelKind): String = when (kind) {
    ChannelKind.WECHAT -> "QR login · Private chats"
    ChannelKind.FEISHU -> "Enterprise app · Long connection"
    ChannelKind.DINGTALK -> "Robot · Stream"
}

@Composable
internal fun ChannelPlatformMark(kind: ChannelKind, size: Dp = 44.dp) {
    val tint = when (kind) {
        ChannelKind.WECHAT -> Color(0xFF94DFAE)
        ChannelKind.FEISHU -> Color(0xFFA9C9FA)
        ChannelKind.DINGTALK -> Color(0xFF9ABFFF)
    }
    val background = when (kind) {
        ChannelKind.WECHAT -> Color(0xFF20302A)
        ChannelKind.FEISHU -> Color(0xFF222B3E)
        ChannelKind.DINGTALK -> Color(0xFF222B3A)
    }
    val image = when (kind) {
        ChannelKind.WECHAT -> ChannelIcons.WeChat
        ChannelKind.FEISHU -> ChannelIcons.Feishu
        ChannelKind.DINGTALK -> ChannelIcons.DingTalk
    }
    Surface(shape = RoundedCornerShape(size * .34f), color = background) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Icon(image, null, Modifier.size(size * .57f).testTag("channel-mark-${kind.name}"), tint)
        }
    }
}

@Composable
internal fun ChannelIconAction(
    icon: ImageVector,
    label: String,
    tag: String,
    enabled: Boolean = true,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(shape = RoundedCornerShape(14.dp),
        color = if (accent) MaterialTheme.colorScheme.primary.copy(alpha = .07f) else Color.Transparent) {
        IconButton(onClick, enabled = enabled, modifier = Modifier.testTag(tag)) {
            Icon(icon, localizeUiText(label), Modifier.size(22.dp),
                tint = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
