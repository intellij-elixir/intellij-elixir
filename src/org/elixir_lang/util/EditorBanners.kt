package org.elixir_lang.util

import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.ui.EditorNotifications

/**
 * Updates the banners of [project]'s editors, unless it is disposed.
 *
 * A project closes under the write lock, so it stays open for this read action. [EditorNotifications] first asked for on
 * a closed project fails to construct, and the platform keeps that failure for every later caller.
 */
suspend fun updateEditorBanners(project: Project) =
    readAction {
        if (!project.isDisposed) EditorNotifications.getInstance(project).updateAllNotifications()
    }
