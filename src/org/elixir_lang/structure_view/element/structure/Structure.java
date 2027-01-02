package org.elixir_lang.structure_view.element.structure;

import com.intellij.ide.util.treeView.smartTree.TreeElement;
import com.intellij.navigation.ItemPresentation;
import com.intellij.psi.ElementDescriptionLocation;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.usageView.UsageViewTypeLocation;
import com.intellij.util.concurrency.annotations.RequiresReadLock;
import org.elixir_lang.psi.*;
import org.elixir_lang.psi.call.Call;
import org.elixir_lang.structure_view.element.Element;
import org.elixir_lang.structure_view.element.ModuleQualifiedName;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

import static org.elixir_lang.psi.call.name.Function.DEFSTRUCT;
import static org.elixir_lang.psi.call.name.Module.KERNEL;
import static org.elixir_lang.psi.impl.QuotableKeywordListImplKt.keywordElements;
import static org.elixir_lang.psi.impl.call.CallImplKt.confirms;
import static org.elixir_lang.psi.impl.call.CallImplKt.finalArguments;
import static org.elixir_lang.psi.impl.call.CallImplKt.finalArity;

public class Structure extends Element<Call> {
    /*
     * Fields
     */

    /*
     * Static Methods
     */

    public static String elementDescription(ElementDescriptionLocation location) {
        String elementDescription = null;

        if (location == UsageViewTypeLocation.INSTANCE) {
            elementDescription = "struct";
        }

        return elementDescription;
    }

    // finalArity, not resolvedFinalArity via isCalling(..., 1) - getChildren() reads finalArguments().
    @RequiresReadLock
    public static boolean is(Call call) {
        return call.isCalling(KERNEL, DEFSTRUCT) && Integer.valueOf(1).equals(finalArity(call)) &&
                confirms(call, KERNEL, DEFSTRUCT);
    }

    /** Whether {@code element} is one of the {@link #fields} of the {@code defstruct} around it. */
    @RequiresReadLock
    static boolean isField(PsiElement element) {
        Call call = PsiTreeUtil.getParentOfType(element, Call.class);

        return call != null && is(call) && fields(call).contains(element);
    }

    /** The elements {@code defstruct} takes its fields from: an atom for a name alone, a pair for one with a default. */
    @RequiresReadLock
    private static List<PsiElement> fields(Call defstruct) {
        PsiElement[] finalArguments = finalArguments(defstruct);

        assert finalArguments != null;
        assert finalArguments.length == 1;

        List<PsiElement> fields = keywordElements(finalArguments[0]);

        return fields != null ? fields : List.of();
    }

    /*
     * Constructors
     */

    public Structure(@NotNull Call call) {
        super(call);
    }

    /*
     * Instance Methods
     */

    /**
     * Returns the children of the tree element.
     *
     * @return the children.
     */
    @Override
    public TreeElement @NotNull [] getChildren() {
        List<TreeElement> childList = new ArrayList<>();

        for (PsiElement field : fields(navigationItem)) {
            if (field instanceof QuotableKeywordPair fieldDefaultValuePair) {
                childList.add(new FieldWithDefaultValue(this, fieldDefaultValuePair));
            } else if (field instanceof ElixirAtom atom) {
                childList.add(new Field(this, atom));
            }
        }

        return childList.toArray(new TreeElement[0]);
    }

    /**
     * Returns the presentation of the tree element.
     *
     * @return the element presentation.
     */
    @NotNull
    @Override
    public ItemPresentation getPresentation() {
        ModuleQualifiedName qualifiedName = ModuleQualifiedName.of(navigationItem, "struct");

        return new org.elixir_lang.navigation.item_presentation.structure.Structure(
                qualifiedName.getLocation(),
                qualifiedName.getName()
        );
    }
}
