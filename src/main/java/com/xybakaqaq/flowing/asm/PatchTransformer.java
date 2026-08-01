package com.xybakaqaq.flowing.asm;

import java.util.Set;

import org.objectweb.asm.tree.ClassNode;

import cpw.mods.modlauncher.api.ITransformer;
import cpw.mods.modlauncher.api.ITransformerVotingContext;
import cpw.mods.modlauncher.api.TargetType;
import cpw.mods.modlauncher.api.TransformerVoteResult;

/**
 * ModLauncher startup path of the ASM framework: wraps one patch class and
 * weaves it into its target during game startup, using {@link PatchEngine}.
 */
public class PatchTransformer implements ITransformer<ClassNode> {
    private final PatchEngine.PatchDef patch;

    public PatchTransformer(String patchClassName) {
        this.patch = PatchEngine.parse(PatchEngine.readClass(PatchTransformer.class.getClassLoader(), patchClassName));
    }

    @Override
    public ClassNode transform(ClassNode input, ITransformerVotingContext context) {
        PatchEngine.apply(input, patch);
        return input;
    }

    @Override
    public TransformerVoteResult castVote(ITransformerVotingContext context) {
        return TransformerVoteResult.YES;
    }

    @Override
    public Set<Target<ClassNode>> targets() {
        return Set.of(Target.targetClass(patch.targetClassName()));
    }

    @Override
    public TargetType<ClassNode> getTargetType() {
        return TargetType.CLASS;
    }
}
