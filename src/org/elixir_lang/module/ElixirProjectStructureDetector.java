package org.elixir_lang.module;

import com.intellij.ide.util.importProject.ModuleDescriptor;
import com.intellij.ide.util.importProject.ProjectDescriptor;
import com.intellij.ide.util.projectWizard.ModuleWizardStep;
import com.intellij.ide.util.projectWizard.importSources.DetectedProjectRoot;
import com.intellij.ide.util.projectWizard.importSources.ProjectFromSourcesBuilder;
import com.intellij.ide.util.projectWizard.importSources.ProjectStructureDetector;
import com.intellij.ide.util.projectWizard.importSources.impl.ProjectFromSourcesBuilderImpl;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ui.configuration.ModulesProvider;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.util.ArrayUtil;
import com.intellij.util.containers.ContainerUtil;
import org.elixir_lang.sdk.choice.PlannedSdks;
import org.elixir_lang.sdk.choice.SdkRowsStep;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import java.io.File;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Created by zyuyou on 2015/5/27.
 *
 */
public class ElixirProjectStructureDetector extends ProjectStructureDetector {
  private static final Pattern ELIXIR_FILE = Pattern.compile(".*\\.exs*");

  @NotNull
  @Override
  public DirectoryProcessingResult detectRoots(@NotNull File dir, File @NotNull [] children, @NotNull File base, @NotNull List<DetectedProjectRoot> result) {
    // Stops at the first Elixir file.
    boolean hasElixirFile = !FileUtil.processFilesRecursively(
      base,
      file -> !(ELIXIR_FILE.matcher(file.getName()).matches() && !file.isDirectory())
    );
    if(hasElixirFile){
      result.add(new DetectedProjectRoot(dir) {
        @NotNull
        @Override
        public String getRootTypeName() {
          return "Elixir";
        }
      });
    }
    return DirectoryProcessingResult.SKIP_CHILDREN;
  }

  /**
   * This detector just for import non-organization project which not like mix-project
   * So that it's no need to detect directories such as libs, deps, tests etc
   * <p>
   * And mix-project will imported by the Builder.java
   * */
  @Override
  public void setupProjectStructure(@NotNull Collection<DetectedProjectRoot> roots, @NotNull ProjectDescriptor projectDescriptor, @NotNull ProjectFromSourcesBuilder builder) {
    // Runs again after Back, so it replaces the modules of the roots chosen before.
    Collection<DetectedProjectRoot> modules = builder.hasRootsFromOtherDetectors(this) ? Collections.emptyList() : roots;
    projectDescriptor.setModules(ContainerUtil.map(
      modules,
      root -> new ModuleDescriptor(root.getDirectory(), ElixirModuleType.getInstance(), ContainerUtil.emptyList())
    ));
  }

  /**
   * The step asking for the Elixir SDK of each of this detector's modules, which an updater of the import writes once they
   * are made, and then syncs their Mix dependency libraries once they are in the project. Only
   * {@link ProjectFromSourcesBuilderImpl} takes updaters, so another builder gets no step.
   */
  @Override
  public List<ModuleWizardStep> createWizardSteps(ProjectFromSourcesBuilder builder, ProjectDescriptor projectDescriptor, Icon stepIcon) {
    if (!(builder instanceof ProjectFromSourcesBuilderImpl sourcesBuilder)) {
      return Collections.emptyList();
    }

    AtomicReference<PlannedSdks> planned = new AtomicReference<>();
    sourcesBuilder.addConfigurationUpdater((project, modelsProvider, modulesProvider) -> {
      Map<Path, Module> modules = modulesByFolder(projectDescriptor, modulesProvider);
      PlannedSdks sdks = planned.get();
      if (sdks != null) {
        // An import that adds no module to an open project leaves its tool manager alone.
        boolean addsNone = modules.isEmpty() && !builder.getContext().isCreatingNewProject();
        sdks.writeByFolder(project, modules, !addsNone);
      }
      if (!modules.isEmpty()) {
        org.elixir_lang.mix.Project.INSTANCE.syncDepsOnceAdded(project, List.copyOf(modules.values()));
      }
    });

    return Collections.singletonList(
      new SdkRowsStep(builder.getContext(), planned::set, builder::getBaseProjectPath, () -> namesByFolder(projectDescriptor))
    );
  }

  /** The name of each of {@code projectDescriptor}'s modules by the folder it goes in, in their order. */
  private static @NotNull Map<Path, String> namesByFolder(@NotNull ProjectDescriptor projectDescriptor) {
    Map<Path, String> names = new LinkedHashMap<>();
    for (ModuleDescriptor module : projectDescriptor.getModules()) {
      names.put(module.getContentRoots().iterator().next().toPath(), module.getName());
    }

    return names;
  }

  /** The module of {@code modulesProvider} made for each of {@code projectDescriptor}'s, by the folder it went in. */
  private static @NotNull Map<Path, Module> modulesByFolder(@NotNull ProjectDescriptor projectDescriptor, @NotNull ModulesProvider modulesProvider) {
    Map<Path, Module> modules = new LinkedHashMap<>();
    for (Path folder : namesByFolder(projectDescriptor).keySet()) {
      String url = VfsUtilCore.fileToUrl(folder.toFile());
      Module made = ContainerUtil.find(
        modulesProvider.getModules(),
        module -> ArrayUtil.contains(url, ModuleRootManager.getInstance(module).getContentRootUrls())
      );
      if (made != null) {
        modules.put(folder, made);
      }
    }

    return modules;
  }
}
