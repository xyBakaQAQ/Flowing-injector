# Hot attachment depends on bytecode metadata and late-bound callbacks. Rename
# classes and members without deleting code or restructuring method bodies.
-dontshrink
-dontoptimize
-forceprocessing

# The private client class loader owns this prefix and its resource paths.
-keeppackagenames com.xybakaqaq.flowing,com.xybakaqaq.flowing.**

# Retain runtime annotations, Java 21 records/nest access and usable crash mappings.
-keepattributes Exceptions,Signature,*Annotation*,InnerClasses,EnclosingMethod,NestHost,NestMembers,Record,PermittedSubclasses,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Manifest and the two reflective bootstrap lookups must keep their contracts.
-keep class com.xybakaqaq.flowing.agent.PatchAgent {
    *;
}
-keep class com.xybakaqaq.flowing.agent.AgentMain {
    public static void onAttach(java.lang.String);
}
-keep class com.xybakaqaq.flowing.agent.FlowingTransformer {
    public <init>();
}

# PatchRegistry constructs metadata class paths; PatchEngine reads these
# annotations and their named elements directly with ASM.
-keep class com.xybakaqaq.flowing.patch.** {
    *;
}
-keep class com.xybakaqaq.flowing.asm.annotation.** {
    *;
}

# ASM is a library during obfuscation and is shaded unchanged afterwards, so
# its API stays compatible with the game parent loader's copy.

# NeoForge discovers event handlers through their runtime annotations.
-keepclassmembers class * {
    @net.neoforged.bus.api.SubscribeEvent <methods>;
}

# Enum names back settings/configuration, and standard reflection uses these methods.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Adapt only complete class-name strings; callback IDs and game method names stay literal.
-adaptclassstrings
-adaptresourcefilecontents META-INF/MANIFEST.MF,META-INF/services/**
