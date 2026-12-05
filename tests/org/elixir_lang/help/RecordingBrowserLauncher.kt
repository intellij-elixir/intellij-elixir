package org.elixir_lang.help

import com.intellij.ide.browsers.BrowserLauncher
import com.intellij.ide.browsers.WebBrowser
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.testFramework.replaceService
import java.io.File
import java.nio.file.Path

/** Records the URLs the IDE is asked to open, in place of opening them. */
class RecordingBrowserLauncher private constructor() : BrowserLauncher() {
    val urls = mutableListOf<String>()

    override fun open(url: String) {
        urls += url
    }

    override fun browse(url: String, browser: WebBrowser?, project: Project?) {
        urls += url
    }

    override fun browse(file: File): Unit = error("no file is opened: $file")

    override fun browse(file: Path): Unit = error("no file is opened: $file")

    companion object {
        fun install(parent: Disposable): RecordingBrowserLauncher = RecordingBrowserLauncher().also {
            ApplicationManager.getApplication().replaceService(BrowserLauncher::class.java, it, parent)
        }
    }
}
