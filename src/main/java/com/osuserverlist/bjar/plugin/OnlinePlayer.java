package com.osuserverlist.bjar.plugin;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.SendMessagePacket;
import com.osuserverlist.bjar.packets.server.UtilServerPackets.NotificationPacket;
import com.osuserverlist.bjar.plugin.api.BanchoPlayer;

/** An online player as plugins see one. */
public record OnlinePlayer(Player player) implements BanchoPlayer {

    @Override
    public int id() {
        return player.getId();
    }

    @Override
    public String name() {
        return player.getUsername();
    }

    @Override
    public int privileges() {
        return player.getServerPrivileges();
    }

    @Override
    public void notify(String message) {
        player.sendPacket(new NotificationPacket(message));
    }

    @Override
    public void message(String text) {
        Player bot = App.server.botPlayer;
        player.sendPacket(new SendMessagePacket(bot.getUsername(), text, player.getUsername(), bot.getId()));
    }

    @Override
    public void restrict() {
        App.server.playerManager.restrict(player);
    }

    @Override
    public void disconnect() {
        App.server.playerManager.disconnect(player);
    }
}
