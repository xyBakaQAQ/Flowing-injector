package com.xybakaqaq.flowing.modules.impl.render;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;

/**
 * Draggable chat replacement: hides the vanilla chat (via ChatComponentPatch)
 * and renders the message log in a panel you can drag while the chat screen is open.
 */
public class Chat extends Module {

    public Chat() {
        super("Chat", "Draggable chat replacement", Category.RENDER);
    }

    @Override
    public String getPatchClass() {
        return "com.xybakaqaq.flowing.patch.ChatComponentPatch";
    }

    @Override
    protected void onDisable() {
        com.xybakaqaq.flowing.render.hud.Chat.restoreVanillaLayout();
    }
}
