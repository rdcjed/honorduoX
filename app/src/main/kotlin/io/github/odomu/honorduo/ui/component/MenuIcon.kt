package io.github.odomu.honorduo.ui.component

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.ui.control.SettingsPart
import top.yukonga.miuix.kmp.basic.Icon

@Composable
internal fun MenuIcon(part: SettingsPart, drawable: Int? = null, color: Color? = null) {
    val (icon, light, dark) = when (part) {
        SettingsPart.Battery, SettingsPart.Bolt -> Triple(R.drawable.ic_card_battery, 0xFF258044, 0xFF78D69A)
        SettingsPart.Wifi -> Triple(R.drawable.ic_card_wifi, 0xFF168C9E, 0xFF72D4DE)
        SettingsPart.Mobile -> Triple(R.drawable.ic_card_signal, 0xFFDC7541, 0xFFFFB493)
        SettingsPart.Clock -> Triple(R.drawable.ic_card_clock, 0xFF9953C7, 0xFFD3A0F0)
        SettingsPart.Readouts -> Triple(R.drawable.ic_card_readouts, 0xFFC4841E, 0xFFF1C77B)
        SettingsPart.Bluetooth -> Triple(R.drawable.ic_card_bluetooth, 0xFF3485D4, 0xFF83BCF1)
        SettingsPart.NetworkSpeed -> Triple(R.drawable.ic_card_speed, 0xFF168C9E, 0xFF72D4DE)
        SettingsPart.Dock -> Triple(R.drawable.ic_card_dock, 0xFF735DC2, 0xFFB9A8F0)
        SettingsPart.Type -> Triple(R.drawable.ic_card_type, 0xFF735DC2, 0xFFB9A8F0)
        SettingsPart.SmartCapsule -> Triple(R.drawable.ic_card_capsule, 0xFF9953C7, 0xFFD3A0F0)
        SettingsPart.Notifications -> Triple(R.drawable.ic_card_notifications, 0xFFC4841E, 0xFFF1C77B)
        SettingsPart.Shade -> Triple(R.drawable.ic_lucide_sliders_horizontal, 0xFF21A28E, 0xFF80D6C6)
        SettingsPart.Trio -> Triple(R.drawable.ic_card_trio, 0xFF9953C7, 0xFFD3A0F0)
        else -> Triple(R.drawable.ic_card_appearance, 0xFF3485D4, 0xFF83BCF1)
    }
    Icon(
        imageVector = ImageVector.vectorResource(drawable ?: icon),
        contentDescription = null,
        modifier = Modifier.size(20.dp),
        tint = color ?: Color(if (isDarkTheme()) dark else light),
    )
}
