package com.folderspan.test

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.folderspan.AndroidContextHolder
import kotlin.test.BeforeTest
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
actual abstract class PlatformUiTest actual constructor() {
    @BeforeTest
    fun initializeAndroidContext() {
        AndroidContextHolder.initialize(InstrumentationRegistry.getInstrumentation().targetContext)
    }
}
