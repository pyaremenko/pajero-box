package com.pajero.sound.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/**
 * Logo slot. branding/logo.png (the user's own asset, private use) is copied by the build to the drawable
 * "brand_logo". Without it a plain text wordmark is shown.
 */
@Composable
fun BrandLogo(height: Dp) {
    val ctx = LocalContext.current
    val id = remember(ctx) { ctx.resources.getIdentifier("brand_logo", "drawable", ctx.packageName) }
    if (id != 0) {
        Image(painterResource(id), contentDescription = "Rockford Fosgate", modifier = Modifier.height(height), contentScale = ContentScale.Fit)
    } else {
        Text("Rockford Fosgate", style = Type.Title.copy(fontSize = (height.value * 0.6f).sp, color = Pal.Text))
    }
}

/**
 * Emblem slot (square). branding/logo_emblem.png is copied to the drawable "brand_emblem" (optional private asset).
 * Without it the old "RF" text is shown.
 */
@Composable
fun BrandEmblem(size: Dp) {
    val ctx = LocalContext.current
    val id = remember(ctx) { ctx.resources.getIdentifier("brand_emblem", "drawable", ctx.packageName) }
    if (id != 0) {
        Image(painterResource(id), contentDescription = "Rockford Fosgate", modifier = Modifier.size(size), contentScale = ContentScale.Fit)
    } else {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Text("RF", style = Type.Title.copy(fontSize = (size.value * 0.45f).sp, color = Pal.Label))
        }
    }
}


/** "0.5.4 (10)" from the installed package. */
@Composable
fun appVersion(): String {
    val ctx = LocalContext.current
    return remember(ctx) {
        runCatching {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            @Suppress("DEPRECATION") "${pi.versionName} (${pi.versionCode})"
        }.getOrDefault("?")
    }
}
