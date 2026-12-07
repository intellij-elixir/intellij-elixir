package org.elixir_lang.mix

import org.elixir_lang.PlatformTestCase

class MixExsTest : PlatformTestCase() {
    fun testAnUmbrellaChildsFileGivesTheChildsMixExs() {
        myFixture.addFileToProject("mix.exs", "")
        val child = myFixture.addFileToProject("apps/child/mix.exs", "").virtualFile
        val script = myFixture.addFileToProject("apps/child/scripts/a.exs", "").virtualFile

        assertEquals(child, MixExs.nearest(script))
    }

    fun testAFolderHoldingAMixExsGivesItsOwn() {
        val mixExs = myFixture.addFileToProject("app/mix.exs", "").virtualFile

        assertEquals(mixExs, MixExs.nearest(mixExs.parent))
    }

    fun testAMixExsGivesItself() {
        val mixExs = myFixture.addFileToProject("app/mix.exs", "").virtualFile

        assertEquals(mixExs, MixExs.nearest(mixExs))
    }

    fun testNoMixExsAboveGivesNull() {
        val script = myFixture.addFileToProject("scripts/a.exs", "").virtualFile

        assertNull(MixExs.nearest(script))
    }
}
