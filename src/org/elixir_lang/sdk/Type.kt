package org.elixir_lang.sdk

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.project.ProjectBundle
import com.intellij.openapi.projectRoots.SdkModificator
import com.intellij.openapi.roots.JavadocOrderRootType
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.util.runWithEdtGuard
import java.nio.file.Path
import java.util.function.Consumer

object Type {
    private val LOG = Logger.getInstance(Type::class.java)

    @JvmStatic
    fun addCodePaths(sdkModificator: SdkModificator) = setCodeRoots(sdkModificator, readCodeRoots(sdkModificator.homePath))

    /** The `ebin` folders under [homePath], read from disk, or `null` with no home, whose SDK keeps the roots it has. */
    fun readCodeRoots(homePath: String?): List<VirtualFile>? {
        if (homePath == null) {
            LOG.warn("homePath is null, cannot add code paths")
            return null
        }
        return buildList { eachEbinRoot(homePath, ::add) }
    }

    /** Replaces the class roots with [codeRoots], as [readCodeRoots] answered them. */
    fun setCodeRoots(sdkModificator: SdkModificator, codeRoots: List<VirtualFile>?) {
        if (codeRoots == null) return

        // Clear existing CLASSES roots to prevent duplicates when refreshing SDK
        sdkModificator.removeRoots(OrderRootType.CLASSES)
        codeRoots.forEach { sdkModificator.addRoot(it, OrderRootType.CLASSES) }
    }

    /** Each `ebin` under [homePath], as [SdkEbinPaths.eachEbinPath] finds them, that the file system has. */
    @JvmStatic
    fun eachEbinRoot(homePath: String, root: (VirtualFile) -> Unit) {
        SdkEbinPaths.eachEbinPath(homePath) { ebin -> ebinPathChainVirtualFile(ebin) { it?.let(root) } }
    }

    @JvmStatic
    fun ebinPathChainVirtualFile(ebinPath: Path, virtualFileConsumer: Consumer<VirtualFile?>) {
        if (!wslCompat.isReachable(ebinPath.toString())) return

        // LocalFileSystem.refreshAndFindFileByNioFile handles both regular paths and WSL UNC paths correctly
        // For WSL paths, ebinPath is already a Windows UNC path thanks to maybeTranslateToUnc in SdkEbinPaths.eachEbinPath
        val virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(ebinPath)

        if (virtualFile != null) {
            virtualFileConsumer.accept(virtualFile)
        }
    }

    @JvmStatic
    fun documentationRootType(): OrderRootType? {
        val rootType = if (ProcessOutput.isSmallIde) {
            null
        } else {
            JavadocOrderRootType.getInstance()
        }

        return rootType
    }

    /**
     * Appends WSL distribution suffix to a string if the SDK home path is in WSL.
     * Used for displaying WSL information in SDK names, status widgets, etc.
     *
     * @param text The base text (e.g., SDK name or version string)
     * @param sdkHomePath The SDK home path to check for WSL
     * @return The text with " (WSL: DistributionName)" appended if WSL, otherwise unchanged
     */
    @JvmStatic
    fun appendWslSuffix(text: String, sdkHomePath: String?): String {
        if (sdkHomePath == null) return text

        return if (wslCompat.isWslUncPath(sdkHomePath)) {
            val distribution = wslCompat.getDistributionByWindowsUncPath(sdkHomePath)
            val distroName = distribution?.msId ?: "WSL"
            "$text (WSL: $distroName)"
        } else {
            text
        }
    }

    /**
     * Creates a home chooser descriptor for SDK configuration with validation.
     *
     * @param presentableName The presentable name of the SDK type (from SdkType.getPresentableName())
     * @param validateSdkHomePath Function to validate the selected path, should throw an exception if invalid
     * @return FileChooserDescriptor configured for SDK home selection
     */
    @JvmStatic
    fun createHomeChooserDescriptor(
        presentableName: String,
        validateSdkHomePath: (VirtualFile) -> Unit
    ): FileChooserDescriptor {
        val descriptor: FileChooserDescriptor =
            object : FileChooserDescriptor(false, true, false, false, false, false) {
                override fun validateSelectedFiles(files: Array<VirtualFile>) {
                    files.firstOrNull()?.let {
                        // The chooser needs the answer before it closes, and calls this on the EDT.
                        runWithEdtGuard("Checking SDK Home...") { validateSdkHomePath(it) }
                    }
                }
            }
        descriptor.title = ProjectBundle.message("sdk.configure.home.title", presentableName)
        return descriptor
    }
}
