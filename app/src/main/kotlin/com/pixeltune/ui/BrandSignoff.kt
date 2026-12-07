package com.pixeltune.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixeltune.R

/*
 * AppsbyAdam brand marks, as in Apods (from the brand kit's tokens and logo SVGs). The app is
 * always dark, so the marks use the kit's chalk and steel on dark.
 */
private val BrandChalk = Color(0xFFEAEAE6)
private val BrandSteel = Color(0xFF7A7D82)

val BrandDisplay = FontFamily(Font(R.font.inter_black, FontWeight.Black))
val BrandMono = FontFamily(Font(R.font.jetbrains_mono_regular, FontWeight.Normal))

/** The maker's sign-off: tag mark, "AppsbyAdam" wordmark and a terminal-style status line. */
@Composable
fun AppsbyAdamSignoff(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val version = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    }
    val status = if (version.isNullOrBlank()) "[ ok ] pixel-tune" else "[ ok ] pixel-tune v$version"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 28.dp, bottom = 12.dp)
            .clearAndSetSemantics {
                contentDescription = "Made by AppsbyAdam. Pixel Tune" + (version?.let { " version $it" } ?: "")
            },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.ic_appsbyadam_tag),
                contentDescription = null,
                modifier = Modifier.size(30.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = BrandChalk)) { append("Apps") }
                    withStyle(SpanStyle(color = BrandSteel)) { append("by") }
                    withStyle(SpanStyle(color = BrandChalk)) { append("Adam") }
                },
                style = TextStyle(
                    fontFamily = BrandDisplay,
                    fontWeight = FontWeight.Black,
                    fontSize = 20.sp,
                    letterSpacing = (-0.4).sp
                ),
                maxLines = 1
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = status,
            style = TextStyle(fontFamily = BrandMono, fontSize = 11.sp, letterSpacing = 0.6.sp, color = BrandSteel),
            maxLines = 1
        )
    }
}
