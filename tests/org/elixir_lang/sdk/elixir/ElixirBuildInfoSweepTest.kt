package org.elixir_lang.sdk.elixir

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.beam.BeamBytes
import com.intellij.openapi.util.io.FileUtil
import org.elixir_lang.sdk.wsl.wslCompat
import java.io.File

/**
 * SDK-wide coverage for [ElixirBuildInfo.elixirOtpRelease] and for
 * [ElixirSdkValidation.otpMatch], against the Elixir/Erlang SDKs this run actually
 * resolved rather than a checked-in BEAM.
 *
 * The CI matrix runs every leg on a different pair, so across a matrix this sweeps the parse over
 * Elixir 1.13 to 1.20 and OTP 25 to 29 - breadth a single fixture cannot give. It also means no
 * `Elixir.System.beam` has to be committed to `testData`.
 *
 * `System.build_info/0` gained its `:otp_release` key in Elixir 1.6, so below that there is nothing
 * to read and declining is correct. Every version this plugin supports is above that floor.
 */
class ElixirBuildInfoSweepTest : PlatformTestCase() {

    fun testResolvedElixirSdkReportsItsOtpMajor() {
        val elixirHome = elixirPath()

        // elixirOtpRelease's contract is a canonical home, and every production caller passes one.
        val otpMajor = onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(wslCompat.canonicalizePath(elixirHome)) }

        assertNotNull(
            "Elixir.System.beam under $elixirHome (Elixir ${System.getenv("ELIXIR_VERSION")}) " +
                    "must report the OTP release it was built against",
            otpMajor,
        )
        assertTrue(
            "OTP major should be numeric, was '$otpMajor'",
            otpMajor!!.isNotEmpty() && otpMajor.all { it.isDigit() },
        )

        // mise names an install `<elixir>-otp-<major>` when it was built for a specific OTP. Where
        // the resolved home carries that, it is an independent statement of the answer. Matched
        // against the install directory's own name, never the whole path: the build's own
        // pairToken() produces `elixir-<v>-otp-<v>` directory names, so an ancestor could otherwise
        // supply an unrelated major.
        Regex("-otp-(\\d+)").find(File(elixirHome).name)?.groupValues?.get(1)?.let { fromPath ->
            assertEquals("Parsed OTP major contradicts the SDK home directory name", fromPath, otpMajor)
        }
    }

    /**
     * The Erlang side is synthetic and deliberately impossible, so the expected result is a non-null
     * pair on every CI leg. Comparing against the real Erlang SDK cannot do that - every configured
     * pair matches by construction, so both sides would be null and the assertion would hold with
     * nothing read at all.
     */
    fun testDetectOtpMismatch_comparesWhatFillingReadFromTheBeam() {
        val elixirHome = elixirPath()

        val erlangHome = FileUtil.createTempDirectory("erlang_home_synthetic", null)
        try {
            val releaseDir = File(erlangHome, "releases/$impossibleOtpMajor")
            assertTrue(releaseDir.mkdirs())
            File(releaseDir, "OTP_VERSION").writeText("$impossibleOtpMajor.0\n")

            val elixirOtpMajor = onBackgroundThread {
                ElixirBuildInfo.elixirOtpRelease(wslCompat.canonicalizePath(elixirHome))
            }
            assertNotNull("Elixir OTP major not detected for $elixirHome", elixirOtpMajor)

            assertFalse(
                "the synthetic Erlang major must not collide with the real Elixir one",
                elixirOtpMajor == impossibleOtpMajor,
            )

            runSuspendOnPooledThread {
                SdkVersionsFiller.fill(elixirHome)
                SdkVersionsFiller.fill(erlangHome.path)
            }

            val mismatch = assertInstanceOf(
                ElixirSdkValidation.otpMatch(elixirHome, erlangHome.path),
                OtpMatch.Mismatch::class.java,
            )
            assertEquals(
                "the Elixir side must be the major read from its BEAM",
                elixirOtpMajor to "$impossibleOtpMajor.0",
                mismatch.elixirOtpMajor to mismatch.otpVersion,
            )
        } finally {
            FileUtil.delete(erlangHome)
            SdkVersionsStore.getInstance().clearForTests()
        }
    }

    /**
     * The half-written shape specifically: a file whose `FOR1..BEAM` header landed but whose chunk
     * list did not. `BeamReader.readResult` opens that as a BEAM with no chunks at all, so it is the atom
     * conversion - not the not-a-BEAM one - that has to reject it.
     *
     * The code conversion beside it is the same defence for a file that loses only its code chunk.
     * Nothing here constructs one: the atom chunk goes first, so any truncation short enough to
     * drop the code chunk drops that too, and no BEAM on disk is missing either.
     */
    fun testElixirOtpRelease_declinesOnATruncatedBeam() {
        val source = File(elixirPath(), "lib/elixir/ebin/Elixir.System.beam")
        val home = FileUtil.createTempDirectory("elixir_home_truncated", null)
        try {
            val beam = File(home, "lib/elixir/ebin/Elixir.System.beam")
            assertTrue(beam.parentFile.mkdirs())

            beam.writeBytes(source.readBytes().copyOf(12))

            // Unwrapped on purpose: an error logged on this path fails the test as an unexpected log
            // rather than being collected and ignored.
            val truncated = onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) }
            assertNull("a BEAM with no chunks cannot report a major", truncated)

            FileUtil.copy(source, beam)

            assertNotNull(
                "a repaired BEAM must be read again",
                onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) },
            )
        } finally {
            FileUtil.delete(home)
        }
    }

    /** `BeamReader.readResult` returns null for bytes that are not a BEAM rather than throwing. */
    fun testElixirOtpRelease_declinesOnAParseFailure() {
        val source = File(elixirPath(), "lib/elixir/ebin/Elixir.System.beam")
        val home = FileUtil.createTempDirectory("elixir_home_corrupt", null)
        try {
            val beam = File(home, "lib/elixir/ebin/Elixir.System.beam")
            assertTrue(beam.parentFile.mkdirs())

            // Readable bytes that are not a BEAM: readBytes succeeds and BeamReader.readResult returns null.
            beam.writeBytes(ByteArray(64))

            // Unwrapped on purpose: an error logged on this path fails the test as an unexpected log
            // rather than being collected and ignored.
            val corrupt = onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) }
            assertNull("a BEAM that does not parse cannot report a major", corrupt)

            FileUtil.copy(source, beam)

            assertNotNull(
                "a repaired BEAM must be read again",
                onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) },
            )
        } finally {
            FileUtil.delete(home)
        }
    }

    /** Cut inside the literal table, after the atom and code chunks it needs have landed. */
    fun testElixirOtpRelease_declinesOnABeamCutOffInsideItsLiterals() {
        val source = File(elixirPath(), "lib/elixir/ebin/Elixir.System.beam")
        val home = FileUtil.createTempDirectory("elixir_home_cut_literals", null)
        try {
            val beam = File(home, "lib/elixir/ebin/Elixir.System.beam")
            assertTrue(beam.parentFile.mkdirs())

            val original = source.readBytes()
            val litT = BeamBytes.chunks(original).first { it.id == "LitT" }
            beam.writeBytes(original.copyOf(litT.data + minOf(100, litT.size / 2)))

            val cut = onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) }
            assertNull("a module cut off inside its literals cannot report a major", cut)

            FileUtil.copy(source, beam)

            assertNotNull(
                "a repaired BEAM must be read again",
                onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) },
            )
        } finally {
            FileUtil.delete(home)
        }
    }

    /** Literals that do not decode are corruption, not a module without `otp_release`. */
    fun testElixirOtpRelease_declinesOnACorruptLiteralTable() {
        val source = File(elixirPath(), "lib/elixir/ebin/Elixir.System.beam")
        val home = FileUtil.createTempDirectory("elixir_home_corrupt_literals", null)
        try {
            val beam = File(home, "lib/elixir/ebin/Elixir.System.beam")
            assertTrue(beam.parentFile.mkdirs())

            beam.writeBytes(BeamBytes.withUndecodableLiteralTable(source.readBytes()))

            val corrupt = onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) }
            assertNull("a module whose literals do not decode cannot report a major", corrupt)

            FileUtil.copy(source, beam)

            assertNotNull(
                "a repaired BEAM must be read again",
                onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) },
            )
        } finally {
            FileUtil.delete(home)
        }
    }

    fun testElixirOtpRelease_declinesOnAReadFailure() {
        val source = File(elixirPath(), "lib/elixir/ebin/Elixir.System.beam")
        val home = FileUtil.createTempDirectory("elixir_home_failure", null)
        try {
            val beam = File(home, "lib/elixir/ebin/Elixir.System.beam")
            assertTrue(beam.parentFile.mkdirs())

            // A directory where the BEAM should be: readBytes throws, which is a failed read rather
            // than a parsed absence.
            assertTrue(beam.mkdir())

            // Unwrapped on purpose: an error logged on this path fails the test as an unexpected log
            // rather than being collected and ignored.
            val first = onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) }
            assertNull("an unreadable BEAM cannot report a major", first)

            assertTrue("could not replace the directory with the real BEAM", beam.delete())
            FileUtil.copy(source, beam)

            assertNotNull(
                "a repaired BEAM must be read again",
                onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) },
            )
        } finally {
            FileUtil.delete(home)
        }
    }

    /** No OTP release will ever carry this major, so a mismatch is guaranteed. */
    private val impossibleOtpMajor = "9001"

    /**
     * A chunk the parsers cannot name must decline, not throw. `Operation.from` throws on any opcode
     * above the 191 this decompiler models, so the first OTP release that adds one would otherwise
     * turn every `Elixir.System.beam` into an error report.
     */
    fun testElixirOtpRelease_declinesOnAnOpcodeItCannotName() {
        val source = File(elixirPath(), "lib/elixir/ebin/Elixir.System.beam")
        val home = FileUtil.createTempDirectory("elixir_home_future_opcode", null)
        try {
            val beam = File(home, "lib/elixir/ebin/Elixir.System.beam")
            assertTrue(beam.parentFile.mkdirs())
            beam.writeBytes(withUnnamedFirstOpcode(source.readBytes()))

            assertNull(
                "an opcode we cannot name is a BEAM we cannot read, not a crash",
                onBackgroundThread { ElixirBuildInfo.elixirOtpRelease(home.path) },
            )
        } finally {
            FileUtil.delete(home)
        }
    }

    /**
     * Overwrites the first instruction byte of the `Code` chunk with opcode 200. Its data starts with five
     * unsigned ints - sub-size, version, max opcode, label count, function count - and the instructions follow.
     */
    private fun withUnnamedFirstOpcode(content: ByteArray): ByteArray {
        val patched = content.copyOf()
        var offset = 12

        while (offset + 8 <= patched.size) {
            val id = String(patched, offset, 4, Charsets.ISO_8859_1)
            val size = (0 until 4).fold(0) { acc, i -> (acc shl 8) or (patched[offset + 4 + i].toInt() and 0xFF) }
            val data = offset + 8

            if (id == "Code") {
                patched[data + 20] = 200.toByte()
                return patched
            }

            offset = data + size + ((4 - size % 4) % 4)
        }

        throw AssertionError("no Code chunk in the BEAM under test")
    }

    private fun elixirPath(): String =
        System.getenv("ELIXIR_LANG_ELIXIR_PATH").also { assertNotNull("ELIXIR_LANG_ELIXIR_PATH not set for the test JVM", it) }!!

    private fun <T> onBackgroundThread(block: () -> T): T =
        onPooledThread { block() }
}
