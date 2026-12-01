package com.avi.mikud.ui.components

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File

/** A QR code drawn black on white (always – scanners need the contrast, also in dark mode). */
@Composable
fun QrImage(text: String, size: Dp = 240.dp) {
    val bmp = remember(text) {
        val hints = mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 1)
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        val px = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(bmp, null, Modifier.background(Color.White).padding(8.dp).size(size), filterQuality = FilterQuality.None)
}

/** Reads a QR code from a photo. Tries two binarizers; returns null when nothing is found. */
fun decodeQr(ctx: Context, uri: Uri): String? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
    val bmp = ctx.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val px = IntArray(bmp.width * bmp.height)
    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    val src = RGBLuminanceSource(bmp.width, bmp.height, px)
    val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.CHARACTER_SET to "UTF-8")
    listOf(BinaryBitmap(HybridBinarizer(src)), BinaryBitmap(GlobalHistogramBinarizer(src))).firstNotNullOfOrNull { b ->
        runCatching { QRCodeReader().decode(b, hints).text }.getOrNull()
    }
}.getOrNull()

/**
 * "Scan a QR code": opens the phone's camera app for one photo (no camera permission needed), then reads
 * the code from it. Calls back with the text, or null if no code was found / the camera was cancelled.
 */
@Composable
fun rememberQrScanner(onResult: (String?) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<Uri?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pending
        onResult(if (ok && uri != null) decodeQr(ctx, uri) else null)
    }
    return {
        val dir = File(ctx.cacheDir, "scan").apply { mkdirs() }
        val f = File(dir, "qr.jpg").apply { delete() }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        pending = uri
        try { launcher.launch(uri) } catch (_: ActivityNotFoundException) { onResult(null) }
    }
}

fun clipboardText(ctx: Context): String? = runCatching {
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
}.getOrNull()

/** Opens WhatsApp with the text ready to send; falls back to the system share sheet. */
fun shareWhatsApp(ctx: Context, text: String) {
    val base = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    for (p in listOf("com.whatsapp", "com.whatsapp.w4b")) {
        try { ctx.startActivity(Intent(base).setPackage(p)); return } catch (_: ActivityNotFoundException) {}
    }
    shareText(ctx, text)
}

fun shareText(ctx: Context, text: String) {
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
