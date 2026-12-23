package com.xybakaqaq.flowing.modules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.xybakaqaq.flowing.modules.impl.combat.AimAssist;
import com.xybakaqaq.flowing.modules.impl.combat.AntiBots;
import com.xybakaqaq.flowing.modules.impl.combat.Criticals;
import com.xybakaqaq.flowing.modules.impl.combat.FakeLag;
import com.xybakaqaq.flowing.modules.impl.combat.KillAura;
import com.xybakaqaq.flowing.modules.impl.combat.KeepSprint;
import com.xybakaqaq.flowing.modules.impl.combat.SuperKnockback;
import com.xybakaqaq.flowing.modules.impl.combat.Teams;
import com.xybakaqaq.flowing.modules.impl.combat.Trigger;
import com.xybakaqaq.flowing.modules.impl.combat.Velocity;
import com.xybakaqaq.flowing.modules.impl.misc.Nickname;
import com.xybakaqaq.flowing.modules.impl.misc.EaseCation;
import com.xybakaqaq.flowing.modules.impl.misc.Debug;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.impl.movement.SafeWalk;
import com.xybakaqaq.flowing.modules.impl.movement.Speed;
import com.xybakaqaq.flowing.modules.impl.movement.Sprint;
import com.xybakaqaq.flowing.modules.impl.movement.TargetStrafe;
import com.xybakaqaq.flowing.modules.impl.player.AutoPlace;
import com.xybakaqaq.flowing.modules.impl.player.AutoTool;
import com.xybakaqaq.flowing.modules.impl.player.Blink;
import com.xybakaqaq.flowing.modules.impl.player.BlockIn;
import com.xybakaqaq.flowing.modules.impl.player.Eagle;
import com.xybakaqaq.flowing.modules.impl.player.Fucker;
import com.xybakaqaq.flowing.modules.impl.player.FastPlace;
import com.xybakaqaq.flowing.modules.impl.player.GhostHand;
import com.xybakaqaq.flowing.modules.impl.player.InventoryHelper;
import com.xybakaqaq.flowing.modules.impl.player.NoRotateSet;
import com.xybakaqaq.flowing.modules.impl.player.PacketMine;
import com.xybakaqaq.flowing.modules.impl.player.AntiFireballs;
import com.xybakaqaq.flowing.modules.impl.player.Scaffold;
import com.xybakaqaq.flowing.modules.impl.render.Animation;
import com.xybakaqaq.flowing.modules.impl.render.BlockHighlight;
import com.xybakaqaq.flowing.modules.impl.render.Camera;
import com.xybakaqaq.flowing.modules.impl.render.Chams;
import com.xybakaqaq.flowing.modules.impl.render.Chat;
import com.xybakaqaq.flowing.modules.impl.render.ClickGUI;
import com.xybakaqaq.flowing.modules.impl.render.Crosshair;
import com.xybakaqaq.flowing.modules.impl.render.ESP;
import com.xybakaqaq.flowing.modules.impl.render.FullBright;
import com.xybakaqaq.flowing.modules.impl.render.FreeLook;
import com.xybakaqaq.flowing.modules.impl.render.HUD;
import com.xybakaqaq.flowing.modules.impl.render.HideArmor;
import com.xybakaqaq.flowing.modules.impl.render.Keystrokes;
import com.xybakaqaq.flowing.modules.impl.render.NameTags;

public class ModuleManager {
    private static final ModuleManager INSTANCE = new ModuleManager();

    private final List<Module> modules = new ArrayList<>();
    private final List<Module> moduleView = Collections.unmodifiableList(modules);
    private final Map<String, Module> modulesByName = new HashMap<>();
    private final Map<Class<? extends Module>, Module> modulesByType = new HashMap<>();
    private final Map<Category, List<Module>> modulesByCategory = new EnumMap<>(Category.class);
    private final List<Module> preTickModules = new ArrayList<>();
    private final List<Module> postTickModules = new ArrayList<>();

    private ModuleManager() {
        register(new Sprint());
        register(new Speed());
        register(new TargetStrafe());
        register(new FullBright());
        register(new HUD());
        register(new ClickGUI());
        register(new Chat());
        register(new BlockHighlight());
        register(new Crosshair());
        register(new Animation());
        register(new Keystrokes());
        register(new ESP());
        register(new NameTags());
        register(new Chams());
        register(new AntiBots());
        register(new AntiFireballs());
        register(new Trigger());
        register(new AimAssist());
        register(new Teams());
        register(new Criticals());
        register(new SuperKnockback());
        register(new KeepSprint());
        register(new FakeLag());
        register(new KillAura());
        register(new Velocity());
        register(new InvMove());
        register(new SafeWalk());
        register(new Scaffold());
        register(new Blink());
        register(new AutoPlace());
        register(new FastPlace());
        register(new GhostHand());
        register(new AutoTool());
        register(new BlockIn());
        register(new Fucker());
        register(new PacketMine());
        register(new Eagle());
        register(new InventoryHelper());
        register(new NoRotateSet());
        register(new Camera());
        register(new HideArmor());
        register(new FreeLook());
        register(new Nickname());
        register(new EaseCation());
        register(new Debug());
        // Resolve mining/cover targets before KillAura can reserve the attack and rotation.
        Module aura = getModule(KillAura.class);
        preTickModules.remove(aura);
        preTickModules.add(preTickModules.indexOf(getModule(Fucker.class)) + 1, aura);
        modulesByCategory.replaceAll((category, group) -> List.copyOf(group));
    }

    public static ModuleManager getInstance() {
        return INSTANCE;
    }

    private void register(Module module) {
        modules.add(module);
        modulesByName.put(module.getName().toLowerCase(Locale.ROOT), module);
        modulesByType.put(module.getClass(), module);
        modulesByCategory.computeIfAbsent(module.getCategory(), category -> new ArrayList<>()).add(module);
        (module.runsBeforeTick() ? preTickModules : postTickModules).add(module);
    }

    public List<Module> getModules() {
        return moduleView;
    }

    public List<Module> getModules(Category category) {
        return modulesByCategory.getOrDefault(category, List.of());
    }

    public Module getModule(String name) {
        return name == null ? null : modulesByName.get(name.toLowerCase(Locale.ROOT));
    }

    public <T extends Module> T getModule(Class<T> type) {
        Module exact = modulesByType.get(type);
        if (exact != null) return type.cast(exact);
        // Retain superclass queries such as getModule(Module.class).
        for (Module module : modules) {
            if (type.isInstance(module)) {
                return type.cast(module);
            }
        }
        return null;
    }

    public void onTick() {
        for (Module module : postTickModules) {
            if (module.isEnabled()) {
                module.onTick();
            }
        }
    }

    /** Ticks modules that must run before the movement packet is sent. */
    public void onPreTick() {
        for (Module module : preTickModules) {
            if (module.isEnabled()) {
                module.onTick();
            }
        }
    }
}
