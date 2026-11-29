package com.dylanvillacorta.lectoryape.inspector

import android.app.KeyguardManager
import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.service.notification.StatusBarNotification

object NotificationExtractor {
    private const val MAX_NON_TEXT_LENGTH = 500
    private const val MAX_BUNDLE_DEPTH = 4

    fun extract(
        context: Context,
        sbn: StatusBarNotification,
        evento: CaptureEvent,
        nowMs: Long = System.currentTimeMillis(),
    ): CapturedNotification {
        val packageName = safeRead { sbn.packageName }
        val appName = safeRead {
            if (packageName.isNullOrBlank()) {
                null
            } else {
                val pm = context.packageManager
                val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(packageName, 0)
                }
                pm.getApplicationLabel(appInfo).toString()
            }
        }
        val opPkg = safeRead {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                sbn.opPkg
            } else {
                null
            }
        }
        val keyguardManager = safeRead {
            context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        }
        val powerManager = safeRead {
            context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        }

        return CapturedNotification(
            evento = evento,
            capturadoEnMs = nowMs,
            postTimeMs = safeRead { sbn.postTime } ?: nowMs,
            packageName = packageName,
            appName = appName,
            opPkg = opPkg,
            key = safeRead { sbn.key },
            id = safeRead { sbn.id },
            tag = safeRead { sbn.tag },
            groupKey = safeRead { sbn.groupKey },
            overrideGroupKey = safeRead { sbn.overrideGroupKey },
            isOngoing = safeRead { sbn.isOngoing },
            isClearable = safeRead { sbn.isClearable },
            isGroup = safeRead { sbn.isGroup },
            userId = safeRead { sbn.user?.hashCode() },
            pantallaBloqueada = safeRead { keyguardManager?.isKeyguardLocked },
            pantallaEncendida = safeRead { powerManager?.isInteractive },
            notification = safeRead { sbn.notification }?.let { extractNotification(it, includePublicVersion = true) },
        )
    }

    private fun extractNotification(
        notification: Notification,
        includePublicVersion: Boolean,
    ): NotificationDetails {
        val flags = safeRead { notification.flags }
        @Suppress("DEPRECATION")
        val priority = safeRead { notification.priority }
        val actions = safeRead {
            notification.actions?.map { action ->
                safeRead { action.title?.toString() }
            }
        } ?: emptyList()

        val extras = safeRead { extractBundleExtras(notification.extras, depth = 0) } ?: emptyMap()
        val publicVersion = if (includePublicVersion) {
            safeRead { notification.publicVersion }?.let { pub ->
                extractNotification(pub, includePublicVersion = false)
            }
        } else {
            null
        }

        return NotificationDetails(
            channelId = safeRead { notification.channelId },
            category = safeRead { notification.category },
            flags = flags,
            visibility = safeRead { notification.visibility },
            priority = priority,
            whenMs = safeRead { notification.`when` },
            number = safeRead { notification.number },
            tickerText = safeRead { notification.tickerText?.toString() },
            color = safeRead { notification.color },
            group = safeRead { notification.group },
            sortKey = safeRead { notification.sortKey },
            isGroupSummary = flags?.let { (it and Notification.FLAG_GROUP_SUMMARY) != 0 },
            actions = actions,
            extras = extras,
            publicVersion = publicVersion,
        )
    }

    internal fun extractBundleExtras(bundle: Bundle?, depth: Int = 0): Map<String, Any?> {
        if (bundle == null) return emptyMap()
        val result = LinkedHashMap<String, Any?>()
        val keys = safeRead { bundle.keySet().toList().sorted() } ?: return result
        for (key in keys) {
            val rawValue = try {
                @Suppress("DEPRECATION")
                bundle.get(key)
            } catch (t: Throwable) {
                result[key] = "${t.javaClass.name}: ${(t.message ?: "").take(MAX_NON_TEXT_LENGTH)}"
                continue
            }
            result[key] = convertExtraValue(rawValue, depth)
        }
        return result
    }

    internal fun convertExtraValue(value: Any?, depth: Int = 0): Any? {
        return when (value) {
            null -> null
            is CharSequence -> value.toString()
            is Boolean, is Int, is Long, is Byte, is Short -> value
            is Float -> if (value.isFinite()) value.toDouble() else value.toString()
            is Double -> if (value.isFinite()) value else value.toString()
            is Char -> value.toString()
            is Bundle -> {
                if (depth >= MAX_BUNDLE_DEPTH) {
                    formatNonTextual(value)
                } else {
                    extractBundleExtras(value, depth + 1)
                }
            }
            is Array<*> -> value.map { item -> convertExtraValue(item, depth + 1) }
            is IntArray -> value.toList()
            is LongArray -> value.toList()
            is FloatArray -> value.map { if (it.isFinite()) it.toDouble() else it.toString() }
            is DoubleArray -> value.map { if (it.isFinite()) it else it.toString() }
            is BooleanArray -> value.toList()
            is ByteArray -> "${value.javaClass.name}: size=${value.size}"
            is ShortArray -> value.toList()
            is CharArray -> String(value)
            is Iterable<*> -> value.map { item -> convertExtraValue(item, depth + 1) }
            else -> formatNonTextual(value)
        }
    }

    internal fun formatNonTextual(value: Any): String {
        val className = safeRead { value.javaClass.name } ?: "Unknown"
        val text = safeRead { value.toString() } ?: ""
        return "$className: ${text.take(MAX_NON_TEXT_LENGTH)}"
    }

    private inline fun <T> safeRead(block: () -> T): T? {
        return try {
            block()
        } catch (_: Throwable) {
            null
        }
    }
}
