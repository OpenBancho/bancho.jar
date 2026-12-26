package com.osuserverlist.bjar.server.scheudler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelInfoPacket;

public class SendChannelInfoTask implements Runnable {

    private static final Logger logger = LoggerFactory.getLogger(SendChannelInfoTask.class);

    @Override
    public void run() {
        try {
            Server server = App.server;

            server.channelManager.getAll().forEach(channel -> {
                if(!channel.isDirty()) return;

                server.playerManager.getAllSessions().forEach(player -> {
                    if(!channel.isVisible()) {
                        if(!channel.getPlayers().contains(player)) {
                            return; // don't send channel info for invisible channels to players that aren't in the channel
                        }
                    }
                    if (!Privileges.hasMask(player.getServerPrivileges(), channel.getReadPriv())) return;
                    player.sendPacket(new ChannelInfoPacket(channel.getAlias(), channel.getDescription(), channel.getPlayerCount()));
                });

                channel.setDirty(false);
            });
        } catch (Throwable t) {
            logger.error("SendChannelInfoTask failed", t);
        }
    }

}
