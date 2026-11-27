package com.dylanvillacorta.lectoryape

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConfigActivityTest {

    @Test
    fun packageNameEsCorrecto() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(context.packageName.startsWith("com.dylanvillacorta.lectoryape"))
    }
}
