package org.elixir_lang.mix.project._import.step;

import com.intellij.ide.JavaUiBundle;
import com.intellij.ide.util.ElementsChooser;
import com.intellij.ide.util.projectWizard.WizardContext;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.projectImport.SelectImportedProjectsStep;
import org.elixir_lang.Icons;
import org.elixir_lang.mix.project.OtpApp;
import org.elixir_lang.mix.project._import.Builder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Created by zyuyou on 15/7/3.
 */
public class SelectOtpApps extends SelectImportedProjectsStep<OtpApp> {
  private final Set<String> myDuplicateModuleNames = new HashSet<>();
  /** The listed apps this import leaves out, which Select All ticks all the same. */
  private Set<OtpApp> myLeftOut = Set.of();

  public SelectOtpApps(@NotNull WizardContext context) {
    super(context);
    fileChooser.addElementsMarkListener((ElementsChooser.ElementsMarkListener<OtpApp>)(element, isMarked) -> {
      evalDuplicates();
      fileChooser.repaint();
    });
  }

  @Override
  public void updateStep() {
    myLeftOut = ((Builder) getBuilder()).leftOut(getWizardContext().getProject());
    super.updateStep();
    evalDuplicates();
  }

  @Override
  public boolean validate() throws ConfigurationException {
    List<OtpApp> ticked = tickedOtpApps();
    getContext().setList(ticked);
    if (ticked.isEmpty()) {
      throw new ConfigurationException(
        JavaUiBundle.message("select.imported.projects.dialog.message.nothing.found"),
        JavaUiBundle.message("select.imported.projects.dialog.title.unable.to.proceed")
      );
    }
    return myDuplicateModuleNames.isEmpty();
  }

  @Override
  protected boolean isElementEnabled(OtpApp otpApp) {
    return !myLeftOut.contains(otpApp);
  }

  @Override
  protected String getElementText(OtpApp otpApp) {
    return otpApp.toString();
  }

  @Nullable
  @Override
  protected Icon getElementIcon(OtpApp otpApp) {
    return myDuplicateModuleNames.contains(otpApp.getName()) ? Icons.MIX_MODULE_CONFLICT : null;
  }

  /** The ticked apps this import makes modules for. */
  private List<OtpApp> tickedOtpApps() {
    List<OtpApp> ticked = new ArrayList<>(fileChooser.getMarkedElements());
    ticked.removeAll(myLeftOut);
    return ticked;
  }

  private void evalDuplicates(){
    List<OtpApp> selectedOtpApps = tickedOtpApps();
    Set<String> contains = new HashSet<>(selectedOtpApps.size());
    myDuplicateModuleNames.clear();
    for (OtpApp otpApp :selectedOtpApps){
      if(!contains.add(otpApp.getName())){
        myDuplicateModuleNames.add(otpApp.getName());
      }
    }
  }

}
