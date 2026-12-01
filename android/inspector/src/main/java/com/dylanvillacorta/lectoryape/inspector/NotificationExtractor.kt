package com.dylanvillacorta.lectoryape.inspector

import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.BaseBundle
import android.os.Build
import android.os.PowerManager
import android.service.notification.StatusBarNotification
import android.util.SparseArray
import com.dylanvillacorta.lectoryape.esquemas.ReconocedorNotificaciones
import com.dylanvillacorta.lectoryape.esquemas.Reconocimiento

object NotificationExtractor {
    private const val MAX_NON_TEXT_LENGTH = 500
    private const val MAX_BUNDLE_DEPTH = 6

    internal fun resolveAppName(context: Context, packageName: String?): String? {
        return safeRead {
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
    }

    fun extract(
        context: Context,
        sbn: StatusBarNotification,
        evento: CaptureEvent,
        nowMs: Long = System.currentTimeMillis(),
        versionInspector: String = BuildConfig.VERSION_NAME,
        permitirShell: Boolean = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
        evaluador: (String?, CharSequence?, CharSequence?, CharSequence?, Boolean) -> Reconocimiento =
            ReconocedorNotificaciones::reconocer,
    ): CapturedNotification {
        val packageName = safeRead { sbn.packageName }
        val appName = resolveAppName(context, packageName)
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

        val notificationDetails = safeRead { sbn.notification }?.let { extractNotification(it, includePublicVersion = true) }
        val reconocimiento = if (evento == CaptureEvent.POSTED || evento == CaptureEvent.ACTIVA_AL_CONECTAR) {
            val extras = notificationDetails?.extras
            InspectorReconocimiento.reconocer(
                packageName = packageName,
                titulo = extras?.get("android.title") as? String,
                texto = extras?.get("android.text") as? String,
                textoLargo = extras?.get("android.bigText") as? String,
                esResumenDeGrupo = notificationDetails?.isGroupSummary == true,
                versionInspector = versionInspector,
                permitirShell = permitirShell,
                evaluador = evaluador,
            )
        } else {
            null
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
            // UserHandle no expone un getter publico de id entero; toString() es API publica estable (p. ej. "UserHandle{0}").
            userId = safeRead { sbn.user?.toString() },
            pantallaBloqueada = safeRead { keyguardManager?.isKeyguardLocked },
            pantallaEncendida = safeRead { powerManager?.isInteractive },
            notification = notificationDetails,
            reconocimiento = reconocimiento,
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

    internal fun extractBundleExtras(bundle: BaseBundle?, depth: Int = 0): Map<String, Any?> {
        if (bundle == null) return emptyMap()
        val result = LinkedHashMap<String, Any?>()
        val keys = try {
            bundle.keySet().toList().sorted()
        } catch (t: Throwable) {
            result["_error"] = formatThrowable(t)
            return result
        }
        for (key in keys) {
            result[key] = try {
                @Suppress("DEPRECATION")
                val rawValue = bundle.get(key)
                convertExtraValue(rawValue, depth)
            } catch (t: Throwable) {
                formatThrowable(t)
            }
        }
        return result
    }

    internal fun convertExtraValue(value: Any?, depth: Int = 0): Any? {
        return try {
            convertExtraValueUnsafe(value, depth)
        } catch (t: Throwable) {
            formatThrowable(t)
        }
    }

    private fun convertExtraValueUnsafe(value: Any?, depth: Int): Any? {
        if (value == null) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && value is Person) {
            return extractPersonInfo(value)
        }
        return when (value) {
            is CharSequence -> safeRead { value.toString() } ?: formatNonTextual(value)
            is Boolean, is Int, is Long, is Byte, is Short -> value
            is Float -> if (value.isFinite()) value.toDouble() else value.toString()
            is Double -> if (value.isFinite()) value else value.toString()
            is Char -> value.toString()
            is BaseBundle -> {
                if (depth >= MAX_BUNDLE_DEPTH) {
                    formatNonTextual(value)
                } else {
                    extractBundleExtras(value, depth + 1)
                }
            }
            is Array<*> -> {
                if (depth >= MAX_BUNDLE_DEPTH) {
                    formatNonTextual(value)
                } else {
                    value.map { item -> convertExtraValue(item, depth + 1) }
                }
            }
            is IntArray -> value.toList()
            is LongArray -> value.toList()
            is FloatArray -> value.map { if (it.isFinite()) it.toDouble() else it.toString() }
            is DoubleArray -> value.map { if (it.isFinite()) it else it.toString() }
            is BooleanArray -> value.toList()
            is ByteArray -> "${value.javaClass.name}: size=${value.size}"
            is ShortArray -> value.toList()
            is CharArray -> String(value)
            is Iterable<*> -> {
                if (depth >= MAX_BUNDLE_DEPTH) {
                    formatNonTextual(value)
                } else {
                    value.map { item -> convertExtraValue(item, depth + 1) }
                }
            }
            is SparseArray<*> -> {
                if (depth >= MAX_BUNDLE_DEPTH) {
                    formatNonTextual(value)
                } else {
                    val map = LinkedHashMap<String, Any?>(value.size())
                    for (i in 0 until value.size()) {
                        map[value.keyAt(i).toString()] = convertExtraValue(value.valueAt(i), depth + 1)
                    }
                    map
                }
            }
            is Uri -> safeRead { value.toString() } ?: formatNonTextual(value)
            is ComponentName -> safeRead { value.flattenToShortString() } ?: formatNonTextual(value)
            is Bitmap -> extractBitmapInfo(value)
            is Icon -> extractIconInfo(value)
            is Intent -> extractIntentInfo(value)
            is PendingIntent -> extractPendingIntentInfo(value)
            is Notification.Action -> extractActionInfo(value)
            is RemoteInput -> extractRemoteInputInfo(value)
            else -> formatNonTextual(value)
        }
    }

    private fun extractPersonInfo(person: Person): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["_type"] = "Person"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            map["name"] = safeRead { person.name?.toString() }
            map["key"] = safeRead { person.key }
            map["uri"] = safeRead { person.uri }
            map["is_bot"] = safeRead { person.isBot }
            map["is_important"] = safeRead { person.isImportant }
        }
        return map
    }

    private fun extractBitmapInfo(bitmap: Bitmap): String {
        val w = safeRead { bitmap.width }
        val h = safeRead { bitmap.height }
        val cfg = safeRead { bitmap.config?.name }
        return "Bitmap(${w}x${h}, config=$cfg)"
    }

    private fun extractIconInfo(icon: Icon): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["_type"] = "Icon"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val type = safeRead { icon.type }
            map["type"] = when (type) {
                Icon.TYPE_BITMAP -> "BITMAP"
                Icon.TYPE_RESOURCE -> "RESOURCE"
                Icon.TYPE_DATA -> "DATA"
                Icon.TYPE_URI -> "URI"
                Icon.TYPE_ADAPTIVE_BITMAP -> "ADAPTIVE_BITMAP"
                Icon.TYPE_URI_ADAPTIVE_BITMAP -> "URI_ADAPTIVE_BITMAP"
                else -> type?.toString()
            }
            if (type == Icon.TYPE_RESOURCE) {
                map["res_package"] = safeRead { icon.resPackage }
                map["res_id"] = safeRead { icon.resId }
            }
            if (type == Icon.TYPE_URI || type == Icon.TYPE_URI_ADAPTIVE_BITMAP) {
                map["uri"] = safeRead { icon.uri.toString() }
            }
        }
        return map
    }

    private fun extractIntentInfo(intent: Intent): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["_type"] = "Intent"
        map["action"] = safeRead { intent.action }
        map["component"] = safeRead { intent.component?.flattenToShortString() }
        map["package"] = safeRead { intent.`package` }
        map["type"] = safeRead { intent.type }
        map["data"] = safeRead { intent.dataString }
        map["categories"] = safeRead { intent.categories?.toList()?.sorted() }
        return map
    }

    private fun extractPendingIntentInfo(pi: PendingIntent): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["_type"] = "PendingIntent"
        map["creator_package"] = safeRead { pi.creatorPackage }
        map["creator_uid"] = safeRead { pi.creatorUid }
        return map
    }

    private fun extractActionInfo(action: Notification.Action): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["_type"] = "Notification.Action"
        map["title"] = safeRead { action.title?.toString() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            map["semantic_action"] = safeRead { action.semanticAction }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            map["is_contextual"] = safeRead { action.isContextual }
        }
        return map
    }

    private fun extractRemoteInputInfo(remoteInput: RemoteInput): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["_type"] = "RemoteInput"
        map["result_key"] = safeRead { remoteInput.resultKey }
        map["label"] = safeRead { remoteInput.label?.toString() }
        map["choices"] = safeRead { remoteInput.choices?.map { it?.toString() } }
        return map
    }

    internal fun formatNonTextual(value: Any): String {
        val className = safeRead { value.javaClass.name } ?: "Unknown"
        val text = safeRead { value.toString() } ?: ""
        return "$className: ${text.take(MAX_NON_TEXT_LENGTH)}"
    }

    private fun formatThrowable(t: Throwable): String {
        val name = safeRead { t.javaClass.name } ?: "Throwable"
        val msg = safeRead { t.message } ?: ""
        return "$name: ${msg.take(MAX_NON_TEXT_LENGTH)}"
    }

    private inline fun <T> safeRead(block: () -> T): T? {
        return try {
            block()
        } catch (_: Throwable) {
            null
        }
    }
}
