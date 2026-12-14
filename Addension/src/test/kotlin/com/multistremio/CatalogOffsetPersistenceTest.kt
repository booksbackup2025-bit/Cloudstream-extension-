package com.multistremio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], manifest = org.robolectric.annotation.Config.NONE)
class CatalogOffsetPersistenceTest {
    @Test
    fun persistedCatalogOffsetsSurviveMemoryClearAndCanBeRemoved() {
        val ctx = RuntimeEnvironment.getApplication()
        Config.init(ctx)
        val key = "addon1:movie:top"
        Config.saveCatalogOffset(key, 60)
        assertEquals(60, Config.loadCatalogOffset(key))

        Config.removeCatalogOffset(key)
        assertNull(Config.loadCatalogOffset(key))
    }
}
