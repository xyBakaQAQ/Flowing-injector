package com.xybakaqaq.flowing.asm;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import cpw.mods.modlauncher.api.IEnvironment;
import cpw.mods.modlauncher.api.ITransformationService;
import cpw.mods.modlauncher.api.ITransformer;

/**
 * Entry point of the raw-ASM framework. Discovered by ModLauncher through
 * META-INF/services/cpw.mods.modlauncher.api.ITransformationService.
 * Patch classes are registered in {@link PatchEngine#PATCH_CLASSES}.
 *
 * <p>NOTE: this startup path only runs while the game starts. Hot-injected
 * games are already past class loading and are patched by the JVMTI path
 * ({@code JvmtiBridge} + flowing.dll) instead.
 */
public class FlowingTransformationService implements ITransformationService {

    @Override
    public String name() {
        return "flowing";
    }

    @Override
    public void initialize(IEnvironment environment) {
    }

    @Override
    public void onLoad(IEnvironment env, Set<String> otherServices) {
    }

    @Override
    public List<ITransformer<?>> transformers() {
        List<ITransformer<?>> transformers = new ArrayList<>();
        for (String patch : PatchEngine.PATCH_CLASSES) {
            transformers.add(new PatchTransformer(patch));
        }
        return transformers;
    }
}
