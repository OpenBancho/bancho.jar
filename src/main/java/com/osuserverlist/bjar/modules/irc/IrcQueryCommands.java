package com.osuserverlist.bjar.modules.irc;

import java.util.List;
import java.util.stream.Collectors;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.models.essentials.Channel;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.Privileges;

/** RFC 1459 informational query commands (LIST, NAMES, TOPIC, MODE, WHO, WHOIS, ISON) for {@link IrcClient}. */
final class IrcQueryCommands {
    private final IrcClient client;

    IrcQueryCommands(IrcClient client) {
        this.client = client;
    }

    void handleList() {
        client.sendNumeric("321", "Channel :Users Name");
        App.server.channelManager.getAll().forEach(channel -> {
            if (!channel.isVisible() || !Privileges.hasMask(client.getPlayer().getServerPrivileges(), channel.getReadPriv())) {
                return;
            }
            String description = channel.getDescription() == null ? "" : channel.getDescription();
            client.sendNumeric("322", channel.getName() + " " + channel.getPlayerCount() + " :" + description);
        });
        client.sendNumeric("323", ":End of /LIST");
    }

    void handleNames(List<String> params) {
        if (params.isEmpty()) {
            client.sendNumeric("461", "NAMES :Not enough parameters");
            return;
        }
        Channel channel = App.server.channelManager.get(params.get(0));
        if (channel == null) {
            client.sendNumeric("403", params.get(0) + " :No such channel");
            return;
        }
        client.sendNames(channel);
    }

    void handleTopic(List<String> params) {
        if (params.isEmpty()) {
            client.sendNumeric("461", "TOPIC :Not enough parameters");
            return;
        }
        Channel channel = App.server.channelManager.get(params.get(0));
        if (channel == null) {
            client.sendNumeric("403", params.get(0) + " :No such channel");
            return;
        }
        client.sendTopic(channel);
    }

    void handleMode(List<String> params) {
        if (params.isEmpty()) {
            return;
        }
        if (params.get(0).startsWith("#")) {
            client.sendNumeric("324", params.get(0) + " +nt");
        } else {
            client.sendNumeric("221", "+i");
        }
    }

    void handleWho(List<String> params) {
        if (!params.isEmpty() && params.get(0).startsWith("#")) {
            Channel channel = App.server.channelManager.get(params.get(0));
            if (channel != null) {
                channel.getPlayers().forEach(member -> {
                    String nick = IrcServer.ircNick(member.getUsername());
                    client.sendNumeric("352", channel.getName() + " " + nick + " " + IrcServer.serverName() + " "
                            + IrcServer.serverName() + " " + nick + " H :0 " + member.getUsername());
                });
            }
        }
        client.sendNumeric("315", (params.isEmpty() ? "*" : params.get(0)) + " :End of /WHO list.");
    }

    void handleWhois(List<String> params) {
        if (params.isEmpty()) {
            client.sendNumeric("431", ":No nickname given");
            return;
        }
        String target = params.get(0);
        Player targetPlayer = App.server.playerManager.getByFilter(p ->
                IrcServer.ircNick(p.getUsername()).equalsIgnoreCase(target));

        if (targetPlayer == null) {
            client.sendNumeric("401", target + " :No such nick");
            return;
        }

        String nick = IrcServer.ircNick(targetPlayer.getUsername());
        client.sendNumeric("311", nick + " " + nick + " " + IrcServer.serverName() + " * :" + targetPlayer.getUsername());

        String channels = App.server.channelManager.getAll().stream()
                .filter(channel -> channel.isVisible() && channel.getPlayers().contains(targetPlayer))
                .map(Channel::getName)
                .collect(Collectors.joining(" "));

        if (!channels.isBlank()) {
            client.sendNumeric("319", nick + " :" + channels);
        }

        client.sendNumeric("312", nick + " " + IrcServer.serverName() + " :bancho.jar");
        client.sendNumeric("318", nick + " :End of /WHOIS list.");
    }

    void handleIson(List<String> params) {
        String online = params.stream()
                .filter(nick -> App.server.playerManager.getByFilter(p ->
                        IrcServer.ircNick(p.getUsername()).equalsIgnoreCase(nick)) != null)
                .collect(Collectors.joining(" "));
        client.sendNumeric("303", ":" + online);
    }
}
