package org.elixir_lang;

import com.google.common.base.CaseFormat;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;

public class ElementTypeFactory {
    /*
     * Static Methods
     */

    @NotNull
    public static IElementType factory(@NotNull String name) {
        return factory("org.elixir_lang.psi.stub.type", name);
    }

    @NotNull
    public static IElementType factory(@NotNull String packageName, @NotNull String name) {
        String className = packageName + "." + CaseFormat.UPPER_UNDERSCORE.to(CaseFormat.UPPER_CAMEL, name);

        try {
            return (IElementType) Class.forName(className).getConstructor(String.class).newInstance(name);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot construct element type " + className + "(\"" + name + "\")", e);
        }
    }

    /*
     * Constructors
     */

    private ElementTypeFactory() {
    }
}
