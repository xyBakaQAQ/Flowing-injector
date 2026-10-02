package com.xybakaqaq.flowing.modules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.xybakaqaq.flowing.modules.impl.combat.AimAssist;
import com.xybakaqaq.flowing.modules.impl.combat.AntiBots;
import com.xybakaqaq.flowing.modules.impl.combat.KillAura;
import com.xybakaqaq.flowing.modules.impl.combat.Teams;
import com.xybakaqaq.flowing.modules.impl.combat.Trigger;
import com.xybakaqaq.flowing.modules.impl.combat.Velocity;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.impl.movement.Sprint;
import com.xybakaqaq.flowing.modules.impl.player.AutoPlace;
import com.xybakaqaq.flowing.modules.impl.player.AutoTool;
import com.xybakaqaq.flowing.modules.impl.player.Eagle;
import com.xybakaqaq.flowing.modules.impl.player.InventoryHelper;
import com.xybakaqaq.flowing.modules.impl.player.Scaffold;
import com.xybakaqaq.flowing.modules.impl.render.Animation;
import com.xybakaqaq.flowing.modules.impl.render.BlockHighlight;
import com.xybakaqaq.flowing.modules.impl.render.Camera;
import com.xybakaqaq.flowing.modules.impl.render.Chat;
import com.xybakaqaq.flowing.modules.impl.render.ClickGUI;
import com.xybakaqaq.flowing.modules.impl.render.Crosshair;
import com.xybakaqaq.flowing.modules.impl.render.ESP;
import com.xybakaqaq.flowing.modules.impl.render.FullBright;
import com.xybakaqaq.flowing.modules.impl.render.HUD;
import com.xybakaqaq.flowing.modules.impl.render.Keystrokes;
import com.xybakaqaq.flowing.modules.impl.render.TargetHUD;

public class ModuleManager {
    private static final ModuleManager INSTANCE = new ModuleManager();

    private final List<Module> modules = new ArrayList<>();

    private ModuleManager() {
        register(new Sprint());
        register(new FullBright());
        register(new HUD());
        register(new ClickGUI());
        register(new TargetHUD());
        register(new Chat());
        register(new BlockHighlight());
        register(new Crosshair());
        register(new Animation());
        register(new Keystrokes());
        register(new ESP());
        register(new AntiBots());
        register(new Trigger());
        register(new AimAssist());
        register(new Teams());
        register(new KillAura());
        register(new Velocity());
        register(new InvMove());
        register(new Scaffold());
        register(new AutoPlace());
        register(new AutoTool());
        register(new Eagle());
        register(new InventoryHelper());
        register(new Camera());
    }

    public static ModuleManager getInstance() {
        return INSTANCE;
    }

    private void register(Module module) {
        modules.add(module);
    }

    public List<Module> getModules() {
        return Collections.unmodifiableList(modules);
    }

    public Module getModule(String name) {
        for (Module module : modules) {
            if (module.getName().equalsIgnoreCase(name)) {
                return module;
            }
        }
        return null;
    }

    public <T extends Module> T getModule(Class<T> type) {
        for (Module module : modules) {
            if (type.isInstance(module)) {
                return type.cast(module);
            }
        }
        return null;
    }

    public void onTick() {
        for (Module module : modules) {
            if (module.isEnabled() && !module.runsBeforeTick()) {
                module.onTick();
            }
        }
    }

    /** Ticks modules that must run before the movement packet is sent. */
    public void onPreTick() {
        for (Module module : modules) {
            if (module.isEnabled() && module.runsBeforeTick()) {
                module.onTick();
            }
        }
    }
}
