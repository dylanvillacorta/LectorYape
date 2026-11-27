package com.dylanvillacorta.lectoryape

import android.Manifest
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import android.text.SpannableString
import android.text.style.StyleSpan
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dylanvillacorta.lectoryape.listener.NotificationLogFormatter
import com.dylanvillacorta.lectoryape.listener.NotificationRecordExtractor
import com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YapeNotificationListenerServiceTest {

    @Test
    fun servicioDeclaradoConPermisoBindNotificationListener() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val component = ComponentName(context, YapeNotificationListenerService::class.java)
        val packageManager = context.packageManager

        val serviceInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getServiceInfo(component, 0)
        }

        assertEquals(
            Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE,
            serviceInfo.permission
        )
        assertTrue(serviceInfo.exported)
    }

    @Test
    fun extractorToleraExtrasNulos() {
        val notif = Notification()
        notif.extras = null

        val record = NotificationRecordExtractor.fromNotification(
            packageName = "com.bcp.innovacxion.yapeapp",
            key = "key-null-extras",
            id = 1,
            tag = null,
            postTimeMs = 1795791930000L,
            isOngoing = false,
            isClearable = true,
            notification = notif
        )

        assertTrue(record.extras.isEmpty())
        val lines = NotificationLogFormatter.formatFullNotification(record)
        assertTrue(lines.any { it == "titulo=<null>" })
    }

    @Test
    fun extractorToleraBitmapSpansBundlesAnidadosYParcelableQueFalla() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val spannedTitle = SpannableString("Yape!").apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, 0)
        }
        val spannedText = SpannableString("María Núñez te envió S/ 88.50").apply {
            setSpan(StyleSpan(Typeface.ITALIC), 0, 5, 0)
        }
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val nestedBundle = Bundle().apply {
            putString("origen", "car")
            putBundle("subNivel", Bundle().apply { putInt("codigo", 7) })
        }

        val extras = Bundle().apply {
            putCharSequence(Notification.EXTRA_TITLE, spannedTitle)
            putCharSequence(Notification.EXTRA_TEXT, spannedText)
            putCharSequence(Notification.EXTRA_BIG_TEXT, "Detalle: ${"Pago S/ 88.50 ".repeat(350)}")
            putParcelable("custom.bitmap", bitmap)
            putBundle("custom.nested", nestedBundle)
            putParcelable("custom.parcelable", ThrowingToStringParcelable("ok"))
        }

        val notif = Notification.Builder(context, "test")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setExtras(extras)
            .build()

        val record = NotificationRecordExtractor.fromNotification(
            packageName = "com.bcp.innovacxion.yapeapp",
            key = "key-complex",
            id = 2,
            tag = "yape",
            postTimeMs = 1795791930000L,
            isOngoing = false,
            isClearable = true,
            notification = notif
        )

        val lines = NotificationLogFormatter.formatFullNotification(record)
        val joined = lines.joinToString("") { line ->
            line.replaceFirst(Regex("^\\[\\d+/\\d+] "), "")
        }

        assertTrue(joined.contains("titulo=Yape!"))
        assertTrue(joined.contains("texto=María Núñez te envió S/ 88.50"))
        assertTrue(joined.contains("bigText=Detalle: ${"Pago S/ 88.50 ".repeat(350)}"))
        assertTrue(joined.contains("Bitmap(8x8"))
        assertTrue(joined.contains("origen (String)=car"))
        assertTrue(joined.contains("codigo (Integer)=7"))
        assertTrue(joined.contains("IllegalStateException"))
        lines.forEach { line ->
            assertTrue(line.length <= NotificationLogFormatter.MAX_LOG_LINE_LENGTH)
        }
        bitmap.recycle()
    }

    @Test
    fun extractorToleraBundleConBadParcelableAlDesparcelar() {
        val rawBundle = Bundle().apply {
            putParcelable("roto", ThrowingUnparcelParcelable())
        }
        val parcel = Parcel.obtain()
        val unparceledBundle = try {
            rawBundle.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            Bundle.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }

        // Al leer keySet()/get() con el ClassLoader por defecto o fallar unparcel, no debe lanzar.
        val extracted = NotificationRecordExtractor.extractExtrasMap(unparceledBundle)
        assertTrue(extracted.isNotEmpty())
    }

    private class ThrowingToStringParcelable(private val value: String) : Parcelable {
        override fun describeContents(): Int = 0
        override fun writeToParcel(dest: Parcel, flags: Int) {
            dest.writeString(value)
        }
        override fun toString(): String = throw IllegalStateException("toString fallo")

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<ThrowingToStringParcelable> =
                object : Parcelable.Creator<ThrowingToStringParcelable> {
                    override fun createFromParcel(source: Parcel): ThrowingToStringParcelable {
                        return ThrowingToStringParcelable(source.readString() ?: "")
                    }
                    override fun newArray(size: Int): Array<ThrowingToStringParcelable?> {
                        return arrayOfNulls(size)
                    }
                }
        }
    }

    private class ThrowingUnparcelParcelable : Parcelable {
        override fun describeContents(): Int = 0
        override fun writeToParcel(dest: Parcel, flags: Int) {
            dest.writeInt(1)
        }

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<ThrowingUnparcelParcelable> =
                object : Parcelable.Creator<ThrowingUnparcelParcelable> {
                    override fun createFromParcel(source: Parcel): ThrowingUnparcelParcelable {
                        throw IllegalArgumentException("unparcel fallo")
                    }
                    override fun newArray(size: Int): Array<ThrowingUnparcelParcelable?> {
                        return arrayOfNulls(size)
                    }
                }
        }
    }
}
