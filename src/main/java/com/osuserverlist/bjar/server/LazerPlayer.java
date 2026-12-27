package com.osuserverlist.bjar.server;

import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;
import com.osuserverlist.bjar.modules.packets.ServerPacketEngine.ServerPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.SendMessagePacket;

/** Somebody who is online in lazer. They look like any other player here, and private messages find their way over the bridge. */
public final class LazerPlayer extends Player {

    public LazerPlayer(int id) {
        super(id, false, "lazer-" + id);
    }

    @Override
    public void sendPacket(ServerPacket packet) {
        if (packet instanceof SendMessagePacket message && !message.getTarget().startsWith("#")) {
            CrossServerBridge.publishPrivateMessage(message.getSenderId(), message.getSenderName(), getId(),
                    message.getMessage(), false);
        }
    }
}
