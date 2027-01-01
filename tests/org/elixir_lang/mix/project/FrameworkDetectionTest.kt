package org.elixir_lang.mix.project

import com.intellij.framework.detection.FacetBasedFrameworkDetector
import com.intellij.framework.detection.FrameworkDetector
import org.elixir_lang.Facet
import org.elixir_lang.PlatformTestCase

/** IntelliJ IDEA's "Frameworks detected" offers, which the detectors registered with it make. */
class FrameworkDetectionTest : PlatformTestCase() {
    /** One would put the facet on the module around a Mix project, which gets a module of its own. */
    fun testNoDetectorOffersTheElixirFacet() {
        val offering = FrameworkDetector.EP_NAME.extensionList.filter { it is FacetBasedFrameworkDetector<*, *> && it.facetType.id == Facet.ID }

        assertEquals(emptyList<FrameworkDetector>(), offering)
    }
}
