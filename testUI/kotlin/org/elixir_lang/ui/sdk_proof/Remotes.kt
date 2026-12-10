package org.elixir_lang.ui.sdk_proof

import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.Document
import com.intellij.driver.sdk.VirtualFile
import com.intellij.driver.sdk.ui.remote.Component
import org.elixir_lang.ui.framework.core.ClassRef

// The chooser's list, its model and each entry's navigation request.

@Remote("javax.swing.JList")
internal interface JListRef {
    fun getModel(): ListModelRef
}

@Remote("javax.swing.ListModel")
internal interface ListModelRef {
    fun getSize(): Int
    fun getElementAt(index: Int): ObjectRef
}

@Remote("java.lang.Object")
internal interface ObjectRef {
    fun getClass(): ClassRef
}

@Remote("com.intellij.codeInsight.navigation.impl.LazyTargetWithPresentation")
internal interface LazyTargetRef {
    fun getRequestor(): NavigationRequestorRef
}

@Remote("com.intellij.codeInsight.navigation.impl.NavigationRequestor")
internal interface NavigationRequestorRef {
    fun navigationRequest(): ObjectRef?
}

@Remote("com.intellij.platform.backend.navigation.impl.SourceNavigationRequest")
internal interface SourceNavigationRequestRef {
    fun getFile(): VirtualFile
    fun getOffsetMarker(): RangeMarkerRef?
}

@Remote("com.intellij.openapi.editor.RangeMarker")
internal interface RangeMarkerRef {
    fun getStartOffset(): Int
    fun getDocument(): Document
}

// The selected editor and the proof file's editors.

@Remote("com.intellij.openapi.fileEditor.FileEditorManager")
internal interface FileEditorsRef {
    fun getAllEditors(file: VirtualFile): Array<FileEditorRef>
}

@Remote("com.intellij.openapi.fileEditor.FileEditor")
internal interface FileEditorRef {
    fun getComponent(): Component
}

// The banners the platform keeps per editor, keyed by the provider's class.

@Remote(serviceInterface = "com.intellij.ui.EditorNotifications", value = "com.intellij.ui.EditorNotificationsImpl")
internal interface EditorNotificationsRef {
    fun getNotificationPanels(fileEditor: FileEditorRef): MapRef
}

@Remote("java.util.Map")
internal interface MapRef {
    fun keySet(): List<ClassRef>
    fun get(key: Any): Component?
}

// Modality: the current state is the non-modal one when no dialog or modal progress is up.

@Remote("com.intellij.openapi.application.ModalityState")
internal interface ModalityStateRef {
    fun current(): ModalityStateRef
    fun nonModal(): ModalityStateRef
}
