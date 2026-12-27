package com.osuserverlist.bjar.modules.irc;

import java.util.Locale;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.essentials.Channel;
import com.osuserverlist.bjar.models.essentials.Match;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelInfoPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelJoinSuccessPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelRevokedPacket;
import com.osuserverlist.bjar.packets.server.SpectateServerPackets.FellowSpectatorJoinedPacket;
import com.osuserverlist.bjar.packets.server.SpectateServerPackets.FellowSpectatorLeftPacket;
import com.osuserverlist.bjar.packets.server.SpectateServerPackets.SpectatorJoinedPacket;
import com.osuserverlist.bjar.packets.server.SpectateServerPackets.SpectatorLeftPacket;

/** Bridges IRC `#mp_<id>`/`#multi_<id>` and `#spec_<nick>` channels to Bancho matches and spectator rooms. */
final class IrcSpecialChannelBridge {
    private static final Logger logger = LoggerFactory.getLogger(IrcSpecialChannelBridge.class);

    private final IrcClient client;

    IrcSpecialChannelBridge(IrcClient client) {
        this.client = client;
    }

    boolean isMatchChannelName(String channelName) {
        String lower = channelName.toLowerCase(Locale.ROOT);
        return lower.startsWith("#multi_") || lower.startsWith("#mp_");
    }

    String matchChannelKey(String channelName) {
        String lower = channelName.toLowerCase(Locale.ROOT);
        String suffix;
        if (lower.startsWith("#multi_")) {
            suffix = channelName.substring("#multi_".length());
        } else if (lower.startsWith("#mp_")) {
            suffix = channelName.substring("#mp_".length());
        } else {
            return null;
        }
        return suffix.matches("\\d+") ? "#multi_" + suffix : null;
    }

    Channel currentMatchChannel() {
        IrcPlayer player = client.getPlayer();
        for (Channel channel : App.server.channelManager.getAll()) {
            if (channel.getName().toLowerCase(Locale.ROOT).startsWith("#multi_")
                    && channel.getPlayers().contains(player)) {
                return channel;
            }
        }
        return null;
    }

    void handleMatchJoin(String channelName, String key) {
        IrcPlayer player = client.getPlayer();
        String channelKey = matchChannelKey(channelName);
        Channel channel = channelKey == null ? null : App.server.channelManager.get(channelKey);

        if (channel == null) {
            client.sendFromServerNotice("No such match. Use /join #multi_<id> (or #mp_<id>) of a live match.");
            client.sendNumeric("403", channelName + " :No such channel");
            return;
        }
        if (channel.getPlayers().contains(player)) {
            return;
        }

        Channel current = currentMatchChannel();
        if (current != null) {
            client.sendFromServerNotice("You are already in " + current.getName()
                    + " - PART it before joining another match.");
            client.sendNumeric("405", channelName + " :You are already in a match channel");
            return;
        }

        Match match = App.server.matchManager.getById(
                (short) Integer.parseInt(channelKey.substring("#multi_".length())));
        if (match != null && match.getBannedIds().contains(player.getId())) {
            client.sendNumeric("474", channelName + " :Cannot join channel (+b) - you are banned from this match");
            return;
        }
        if (match != null && !match.getRefereeIds().contains(player.getId())) {
            String password = match.getRoomPassword();
            if (password != null && !password.isEmpty() && !password.equals(key)) {
                client.sendNumeric("475", channelName + " :Cannot join channel (+k) - incorrect match password");
                client.sendFromServerNotice("This match is password-protected. Use: /join " + channelName + " <password>");
                return;
            }
        }

        App.server.channelManager.forceJoinChannel(channelKey, player);
        client.sendRawQuietly(":" + IrcServer.hostmask(player) + " JOIN :" + channelKey);
        client.sendTopic(channel);
        client.sendNames(channel);
        logger.info("IRC user {} joined match channel {}", player, channelKey);
    }

    void handleMatchPart(String channelName) {
        IrcPlayer player = client.getPlayer();
        String key = matchChannelKey(channelName);
        Channel channel = key == null ? null : App.server.channelManager.get(key);

        if (channel == null || !channel.getPlayers().contains(player)) {
            client.sendNumeric("442", channelName + " :You're not on that channel");
            return;
        }

        App.server.channelManager.forceLeaveChannel(key, player);
        client.sendRawQuietly(":" + IrcServer.hostmask(player) + " PART :" + key);
        logger.info("IRC user {} left match channel {}", player, key);
    }

    boolean isSpectatorChannelName(String channelName) {
        String lower = channelName.toLowerCase(Locale.ROOT);
        return lower.startsWith("#spec_") || lower.startsWith("#spectator_");
    }

    String ircSpectatorName(Player host) {
        return "#spec_" + IrcServer.ircNick(host.getUsername());
    }

    Player resolveSpectatorHost(String channelName) {
        String lower = channelName.toLowerCase(Locale.ROOT);
        String suffix;
        if (lower.startsWith("#spectator_")) {
            suffix = channelName.substring("#spectator_".length());
        } else if (lower.startsWith("#spec_")) {
            suffix = channelName.substring("#spec_".length());
        } else {
            return null;
        }
        if (suffix.isBlank()) {
            return null;
        }
        if (suffix.matches("\\d+")) {
            Player byId = App.server.playerManager.getById(Integer.parseInt(suffix));
            if (byId != null) {
                return byId;
            }
        }
        String nickName = suffix.replace('_', ' ');
        return App.server.playerManager.getByFilter(p ->
                p.getUsername().equalsIgnoreCase(nickName)
                        || IrcServer.ircNick(p.getUsername()).equalsIgnoreCase(suffix));
    }

    Channel resolveSpectatorChannel(String channelName) {
        Player host = resolveSpectatorHost(channelName);
        return host == null ? null : App.server.channelManager.get("#spec_" + host.getId());
    }

    String ircChannelTarget(String banchoTarget) {
        IrcPlayer player = client.getPlayer();
        if (banchoTarget.equalsIgnoreCase("#spectator")) {
            Player host = player.getSpectating();
            if (host == null && !player.getSpectators().isEmpty()) {
                host = player;
            }
            if (host != null) {
                return ircSpectatorName(host);
            }
        }
        if (banchoTarget.equalsIgnoreCase("#multiplayer")) {
            Channel matchChannel = currentMatchChannel();
            if (matchChannel != null) {
                return matchChannel.getName();
            }
        }
        return banchoTarget;
    }

    void handleSpectateJoin(String channelName) {
        IrcPlayer player = client.getPlayer();
        Player host = resolveSpectatorHost(channelName);

        if (host == null) {
            client.sendFromServerNotice("No such player to spectate. Use /join #spec_<nickname> of an online player.");
            client.sendNumeric("403", channelName + " :No such channel");
            return;
        }
        if (host.getId() == player.getId()) {
            client.sendFromServerNotice("You cannot spectate yourself.");
            return;
        }
        if (host.isBot()) {
            client.sendFromServerNotice("You cannot spectate a bot.");
            return;
        }
        startSpectatingFromIrc(host);
    }

    void startSpectatingFromIrc(Player host) {
        Server server = App.server;
        IrcPlayer player = client.getPlayer();

        Player currentHost = player.getSpectating();
        if (currentHost != null) {
            if (currentHost.getId() == host.getId()) {
                return;
            }
            stopSpectatingFromIrc();
        }

        String channelName = "#spec_" + host.getId();
        Channel channel = server.channelManager.get(channelName);
        if (channel == null) {
            channel = Channel.builder().id(channelName).alias("#spectator").name(channelName)
                    .description("Spectator channel for " + host.getUsername())
                    .autoJoin(false)
                    .readPriv(0)
                    .writePriv(0)
                    .visible(false)
                    .build();
            server.channelManager.add(channel);
            server.channelManager.forceJoinChannel(channelName, host);
            host.sendPacket(new ChannelJoinSuccessPacket(channel.getAlias()));
            host.sendPacket(new ChannelInfoPacket(
                    channel.getAlias(), channel.getDescription(), (short) channel.getPlayerCount()));
        }

        server.channelManager.forceJoinChannel(channelName, player);

        if (!player.isStealth()) {
            FellowSpectatorJoinedPacket joinedPacket = new FellowSpectatorJoinedPacket(player.getId());
            for (Player spectator : host.getSpectators()) {
                spectator.sendPacket(joinedPacket);
            }
            host.sendPacket(new SpectatorJoinedPacket(player.getId()));
        }

        host.getSpectators().add(player);
        player.setSpectating(host);

        String ircName = ircSpectatorName(host);
        client.sendRawQuietly(":" + IrcServer.hostmask(player) + " JOIN :" + ircName);

        String description = channel.getDescription();
        if (description == null || description.isBlank()) {
            client.sendNumeric("331", ircName + " :No topic is set");
        } else {
            client.sendNumeric("332", ircName + " :" + description);
        }

        String names = channel.getPlayers().stream()
                .map(member -> IrcServer.ircNick(member.getUsername()))
                .collect(Collectors.joining(" "));
        client.sendNumeric("353", "= " + ircName + " :" + names);
        client.sendNumeric("366", ircName + " :End of /NAMES list.");
        logger.info("IRC user {} started spectating {}", player, host);
    }

    void handleSpectatePart(String channelName) {
        IrcPlayer player = client.getPlayer();
        Player host = player.getSpectating();
        if (host == null) {
            client.sendNumeric("442", channelName + " :You're not spectating anyone");
            return;
        }
        String ircName = ircSpectatorName(host);
        stopSpectatingFromIrc();
        client.sendRawQuietly(":" + IrcServer.hostmask(player) + " PART :" + ircName);
    }

    void stopSpectatingFromIrc() {
        Server server = App.server;
        IrcPlayer player = client.getPlayer();
        Player host = player.getSpectating();
        if (host == null) {
            return;
        }

        host.getSpectators().remove(player);
        player.setSpectating(null);
        host.sendPacket(new SpectatorLeftPacket(player.getId()));

        String channelName = "#spec_" + host.getId();
        Channel channel = server.channelManager.get(channelName);
        if (channel != null) {
            server.channelManager.forceLeaveChannel(channelName, player);

            ChannelInfoPacket infoPacket = new ChannelInfoPacket(
                    channel.getAlias(), channel.getDescription(), (short) channel.getPlayerCount());
            FellowSpectatorLeftPacket leftPacket = new FellowSpectatorLeftPacket(player.getId());
            for (Player spectator : host.getSpectators()) {
                spectator.sendPacket(leftPacket);
                spectator.sendPacket(infoPacket);
            }
            host.sendPacket(infoPacket);

            if (host.getSpectators().isEmpty()) {
                server.channelManager.forceLeaveChannel(channelName, host);
                host.sendPacket(new ChannelRevokedPacket(channel.getAlias()));
                server.channelManager.removeChannel(channelName);
            }
        }
        logger.info("IRC user {} stopped spectating {}", player, host);
    }
}
