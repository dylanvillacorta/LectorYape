package com.dylanvillacorta.lectoryape.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ConfiguracionLocalRetrasoTest {

    @Test
    fun devuelveDiezSegundosPorDefectoCuandoNoHayClaveGuardada() {
        val config = ConfiguracionLocal(MemoriaSharedPreferences())

        assertEquals(10, config.obtenerRetrasoCancelacionSegundos())
        assertEquals(10_000L, config.obtenerRetrasoCancelacionMs())
    }

    @Test
    fun guardaYLeeValoresDentroDelRangoPermitido() {
        val config = ConfiguracionLocal(MemoriaSharedPreferences())

        listOf(0, 5, 10, 30, 60, 300).forEach { segundos ->
            config.guardarRetrasoCancelacionSegundos(segundos)
            assertEquals(segundos, config.obtenerRetrasoCancelacionSegundos())
            assertEquals(segundos * 1_000L, config.obtenerRetrasoCancelacionMs())
        }
    }

    @Test
    fun valoresFueraDeRangoAlLeerVuelvenAlValorPorDefectoSinFallar() {
        val prefs = MemoriaSharedPreferences()
        val config = ConfiguracionLocal(prefs)

        listOf(-1, -50, 301, 9999, Int.MIN_VALUE, Int.MAX_VALUE).forEach { invalido ->
            prefs.edit().putInt(ConfiguracionLocal.KEY_RETRASO_CANCELACION_SEGUNDOS, invalido).apply()
            assertEquals(10, config.obtenerRetrasoCancelacionSegundos())
            assertEquals(10_000L, config.obtenerRetrasoCancelacionMs())
        }
    }

    @Test
    fun valoresCorruptosAlLeerVuelvenAlValorPorDefectoSinFallar() {
        val prefs = MemoriaSharedPreferences()
        val config = ConfiguracionLocal(prefs)

        prefs.putRaw(ConfiguracionLocal.KEY_RETRASO_CANCELACION_SEGUNDOS, "corrupto")
        assertEquals(10, config.obtenerRetrasoCancelacionSegundos())

        prefs.putRaw(ConfiguracionLocal.KEY_RETRASO_CANCELACION_SEGUNDOS, 25L)
        assertEquals(10, config.obtenerRetrasoCancelacionSegundos())

        prefs.putRaw(ConfiguracionLocal.KEY_RETRASO_CANCELACION_SEGUNDOS, true)
        assertEquals(10, config.obtenerRetrasoCancelacionSegundos())

        prefs.putRaw(ConfiguracionLocal.KEY_RETRASO_CANCELACION_SEGUNDOS, 12.5f)
        assertEquals(10, config.obtenerRetrasoCancelacionSegundos())
    }

    @Test
    fun guardarFueraDeRangoLanzaExcepcion() {
        val config = ConfiguracionLocal(MemoriaSharedPreferences())

        assertThrows(IllegalArgumentException::class.java) {
            config.guardarRetrasoCancelacionSegundos(-1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            config.guardarRetrasoCancelacionSegundos(301)
        }
    }
}

private class MemoriaSharedPreferences : SharedPreferences {
    private val data = LinkedHashMap<String, Any?>()

    fun putRaw(key: String, value: Any?) {
        data[key] = value
    }

    override fun getAll(): MutableMap<String, *> = HashMap(data)

    override fun getString(key: String?, defValue: String?): String? {
        if (key == null || !data.containsKey(key)) return defValue
        return data[key] as String?
    }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
        if (key == null || !data.containsKey(key)) return defValues
        return data[key] as MutableSet<String>?
    }

    override fun getInt(key: String?, defValue: Int): Int {
        if (key == null || !data.containsKey(key)) return defValue
        return data[key] as Int
    }

    override fun getLong(key: String?, defValue: Long): Long {
        if (key == null || !data.containsKey(key)) return defValue
        return data[key] as Long
    }

    override fun getFloat(key: String?, defValue: Float): Float {
        if (key == null || !data.containsKey(key)) return defValue
        return data[key] as Float
    }

    override fun getBoolean(key: String?, defValue: Boolean): Boolean {
        if (key == null || !data.containsKey(key)) return defValue
        return data[key] as Boolean
    }

    override fun contains(key: String?): Boolean = key != null && data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = EditorImpl()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class EditorImpl : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private var clear = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = values?.toMutableSet()
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = REMOVE_SENTINEL
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clear = true
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clear) data.clear()
            pending.forEach { (k, v) ->
                if (v === REMOVE_SENTINEL) data.remove(k) else data[k] = v
            }
        }
    }

    private companion object {
        private val REMOVE_SENTINEL = Any()
    }
}
