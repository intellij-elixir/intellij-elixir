package org.elixir_lang.jps.builder.model;

import org.elixir_lang.sdk.erlang_dependent.ErlangPairing;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.jps.model.ex.JpsElementBase;

public class SdkProperties extends JpsElementBase<SdkProperties> {
    @Nullable
    private String erlangSdkName;
    @Nullable
    private String erlangSdkHomePath;

    public SdkProperties(@Nullable String erlangSdkName) {
        this.erlangSdkName = erlangSdkName;
    }

    @NotNull
    @Override
    // JPS element API still calls createCopy despite removal deprecation.
    @SuppressWarnings("removal")
    public SdkProperties createCopy() {
        SdkProperties copy = new SdkProperties(erlangSdkName);
        copy.setErlangSdkHomePath(erlangSdkHomePath);
        return copy;
    }

    @Override
    // JPS element API still calls applyChanges despite removal deprecation.
    @SuppressWarnings("removal")
    public void applyChanges(@NotNull SdkProperties modified) {
        // not supported
    }

    @Nullable
    public String getErlangSdkName() {
        return erlangSdkName;
    }

    @NotNull
    public String ensureErlangSdkName() throws ErlangSdkNameMissing {
        String erlangSdkName = ErlangPairing.storedName(this.erlangSdkName);

        if (erlangSdkName == null) {
            throw new ErlangSdkNameMissing();
        }

        return erlangSdkName;
    }

    public void setErlangSdkName(@Nullable String erlangSdkName) {
        this.erlangSdkName = erlangSdkName;
    }

    @Nullable
    public String getErlangSdkHomePath() {
        return erlangSdkHomePath;
    }

    public void setErlangSdkHomePath(@Nullable String erlangSdkHomePath) {
        this.erlangSdkHomePath = erlangSdkHomePath;
    }
}
