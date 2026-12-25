package org.elixir_lang.mix.project

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.project.Project
import com.intellij.testFramework.createTestOpenProjectOptions
import kotlinx.coroutines.runBlocking
import java.nio.file.Path

/** As File > Open on the folder [dir] ends. */
internal fun fileOpen(dir: Path): Project = fileOpenOn(dir, dir)

/**
 * As File > Open on [target], in the project folder [dir], ends. File > Open runs the directory configurators on a
 * folder no other processor opens; the test options turn them off, and from 2026.3 the platform's processor keeps that.
 */
internal fun fileOpenOn(target: Path, dir: Path): Project = runBlocking {
    ProjectUtil.openOrImportAsync(target, createTestOpenProjectOptions().copy(projectRootDir = dir, runConfigurators = true))
} ?: error("File > Open on $target opened no project")
