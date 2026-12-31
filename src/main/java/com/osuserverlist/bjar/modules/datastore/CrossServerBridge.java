package com.osuserverlist.bjar.modules.datastore;

import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.handlers.osu.social.OsuReportHandler;
import com.osuserverlist.bjar.models.essentials.Channel;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.modules.chat.ChatLog;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.SendMessagePacket;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.modules.main.GeoLocation;
import com.osuserverlist.bjar.repos.MailRepository;
import com.osuserverlist.bjar.repos.UserRepository;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserSilencedPacket;
import com.osuserverlist.bjar.packets.server.UtilServerPackets.NotificationPacket;

import redis.clients.jedis.JedisPubSub;

/**
 * Redis Pub/Sub bridge ({@value #CHANNEL}) syncing moderation, alerts,
 * beatmap status changes, and public chat between bancho.jar and lazer.jar.
 */
public final class CrossServerBridge {

    private static final Logger logger = LoggerFactory.getLogger(CrossServerBridge.class);

    public static final String CHANNEL = "bjar:events";
    private static final String ACTIONS = "openbancho:actions";
    public static final String SOURCE = "bancho";
    /** Channels that only exist on this server. All others are the ones of the database, which both servers have. */
    private static final List<String> OWN_CHANNELS = List.of("#multi", "#spec", "#highlight");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static volatile boolean running = false;
    private static volatile JedisPubSub activeSub;
    private static Thread subscriberThread;

    private CrossServerBridge() {
    }

    public static synchronized void start(Server server) {
        if (running) {
            return;
        }
        running = true;
        subscriberThread = Thread.ofPlatform()
                .daemon(true)
                .name("bjar-events-sub")
                .start(() -> subscribeLoop(server));
    }

    public static synchronized void stop() {
        running = false;
        JedisPubSub sub = activeSub;
        if (sub != null && sub.isSubscribed()) {
            try {
                sub.unsubscribe();
            } catch (Exception ignored) {
            }
        }
        activeSub = null;
        if (subscriberThread != null) {
            subscriberThread.interrupt();
            subscriberThread = null;
        }
    }

    private static void subscribeLoop(Server server) {
        while (running) {
            try {
                JedisPubSub sub = new JedisPubSub() {
                    @Override
                    public void onMessage(String channel, String message) {
                        if (!CHANNEL.equals(channel)) {
                            return;
                        }
                        try {
                            handleEvent(server, message);
                        } catch (Exception e) {
                            logger.warn("Failed to handle cross-server event: {}", e.getMessage());
                        }
                    }
                };
                activeSub = sub;
                Redis.getClient().subscribe(sub, CHANNEL);
            } catch (Exception e) {
                if (running) {
                    logger.warn("CrossServerBridge subscription dropped, retrying: {}", e.getMessage());
                    try {
                        Thread.sleep(2000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            } finally {
                activeSub = null;
            }
        }
    }

    /** Whether lazer has this channel too. */
    public static boolean isShared(String channel) {
        return channel != null && channel.startsWith("#") && OWN_CHANNELS.stream().noneMatch(channel::startsWith);
    }

    public static void handleEvent(Server server, String json) {
        JsonNode event = parseEvent(json);
        if (event == null || !event.hasNonNull("type")) {
            return;
        }

        String type = event.get("type").asText();
        switch (type) {
            case "chat_message" -> {
                if (SOURCE.equals(event.path("source").asText(""))) {
                    return;
                }
                String channelName = event.path("channel").asText("");
                if (!isShared(channelName)) {
                    return;
                }
                Channel channel = server.channelManager.get(channelName);
                if (channel == null) {
                    return;
                }
                int userId = event.path("user_id").asInt(0);
                String username = event.path("username").asText("");
                String message = event.path("message").asText("");
                if (username.isEmpty() || message.isEmpty()) {
                    return;
                }
                ChatLog.add(channelName, userId, message);
                SendMessagePacket packet = new SendMessagePacket(username, message, channelName, userId);
                channel.getPlayers().forEach(p -> {
                    if (!p.isBot()) {
                        p.sendPacket(packet);
                    }
                });
                runCommand(server, userId, message, channelName, channel.getPlayers());
            }
            case "private_message" -> {
                if (!SOURCE.equals(event.path("source").asText(""))) {
                    receivePrivateMessage(server, event.path("user_id").asInt(0), event.path("username").asText(""),
                            event.path("target_id").asInt(0), event.path("message").asText(""));
                }
            }
            case "player_location" -> learnCountry(event.path("user_id").asInt(0), event.path("ip").asText(""));
            // Already in the staff log: lazer.jar wrote it there
            case "report" -> OsuReportHandler.notifyStaff(event.path("reporter").asText(),
                    event.path("target").asText(), event.path("reason").asText());
            case "server_alert" -> {
                String message = event.path("message").asText("");
                if (message.isEmpty()) {
                    return;
                }
                NotificationPacket packet = new NotificationPacket(message);
                server.playerManager.getAllSessions().forEach(p -> {
                    if (!p.isBot()) {
                        p.sendPacket(packet);
                    }
                });
            }
            case "user_restrict" -> {
                int userId = event.path("user_id").asInt(0);
                if (userId <= 0) {
                    return;
                }
                for (Player p : server.playerManager.getAllSessions()) {
                    if (p.getId() == userId && !p.isBot()) {
                        server.playerManager.restrict(p);
                    }
                }
            }
            case "user_silence" -> {
                int userId = event.path("user_id").asInt(0);
                int until = event.path("until").asInt(0);
                if (userId <= 0) {
                    return;
                }
                for (Player p : server.playerManager.getAllSessions()) {
                    if (p.getId() == userId && !p.isBot()) {
                        if (until > 0) {
                            server.playerManager.silence(p, until);
                        } else {
                            server.playerManager.unsilence(p);
                        }
                    } else if (until > 0 && !p.isBot()) {
                        p.sendPacket(new UserSilencedPacket(userId));
                    }
                }
            }
            case "beatmap_status" -> logger.debug("Received beatmap_status event md5={} set_id={}",
                    event.path("md5").asText(""), event.path("set_id").asLong(0));
            default -> {
            }
        }
    }

    public static void publishBeatmapStatus(String md5, long setId) {
        publish(encodeBeatmapStatus(md5, setId));
    }

    /** Tells other programs what staff and players did, on a channel of its own: see "Action notifications" in the README. */
    public static void publishAction(int fromId, int toId, String action, String message) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("action", action);
        node.put("from_id", fromId);
        node.put("to_id", toId);
        node.put("message", message);
        node.put("time", System.currentTimeMillis() / 1000);
        publish(ACTIONS, node.toString());
    }

    public static void publishUserRestrict(int userId) {
        publish(encodeUserRestrict(userId));
    }

    public static void publishUserSilence(int userId, int until) {
        publish(encodeUserSilence(userId, until));
    }

    /** lazer.jar would find it in the database, but only half a minute later. */
    public static void publishPpSystem(String id) {
        publish(MAPPER.createObjectNode().put("type", "pp_system").put("system", id).toString());
    }

    public static void publishServerAlert(String message) {
        publish(encodeServerAlert(message));
    }

    public static void publishChatMessage(String channel, int userId, String username, String message) {
        if (!isShared(channel)) {
            return;
        }
        publish(encodeChatMessage(channel, userId, username, message));
    }

    /** @param isMail whether it was written earlier, while the receiver was not online */
    public static void publishPrivateMessage(int userId, String username, int targetId, String message, boolean isMail) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("type", "private_message");
        node.put("source", SOURCE);
        node.put("user_id", userId);
        node.put("username", username == null ? "" : username);
        node.put("target_id", targetId);
        node.put("message", message == null ? "" : message);
        node.put("mail", isMail);
        publish(node.toString());
    }

    /** Not on the thread of the bridge: a command may take a while, and the chat has to go on. */
    private static void runCommand(Server server, int userId, String message, String target, Set<Player> receivers) {
        Thread.ofVirtual().name("lazer-command").start(() -> {
            try {
                server.lazerPlayers.runCommand(userId, message, target, receivers);
            } catch (RuntimeException e) {
                logger.error("A command from lazer failed: {}", message, e);
            }
        });
    }

    /** From lazer, which has checked already that neither of the two blocks the other. */
    private static void receivePrivateMessage(Server server, int userId, String username, int targetId, String message) {
        if (userId <= 0 || targetId <= 0 || username.isEmpty() || message.isEmpty()) {
            return;
        }
        Player target = server.playerManager.getById(targetId);
        if (target == null) {
            // Not online in lazer either: the message waits until they are back.
            if (server.lazerPlayers.getById(targetId) == null) {
                MailRepository.create(userId, targetId, message);
            }
            return;
        }
        if (target.isBot()) {
            runCommand(server, userId, message, target.getUsername(), Set.of());
            return;
        }
        if (target.isFriendOnlyDms() && !target.getFriends().contains(userId)) {
            publishPrivateMessage(server.botPlayer.getId(), server.botPlayer.getUsername(), userId, target.getUsername()
                    + " is currently blocking private messages from people not on their friends list.", false);
            return;
        }
        target.sendPacket(new SendMessagePacket(username, message, target.getUsername(), userId));
        if (target.getAwayMessage() != null && !target.getAwayMessage().isBlank()) {
            publishPrivateMessage(targetId, target.getUsername(), userId, "is away: " + target.getAwayMessage(), false);
        }
    }

    private static void publish(String payload) {
        publish(CHANNEL, payload);
    }

    private static void publish(String channel, String payload) {
        try {
            Redis.getClient().publish(channel, payload);
        } catch (Exception e) {
            logger.warn("Could not publish cross-server event: {}", e.getMessage());
        }
    }

    public static String encodeBeatmapStatus(String md5, long setId) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("type", "beatmap_status");
        node.put("md5", md5 == null ? "" : md5);
        node.put("set_id", setId);
        return node.toString();
    }

    public static String encodeUserRestrict(int userId) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("type", "user_restrict");
        node.put("user_id", userId);
        return node.toString();
    }

    public static String encodeUserSilence(int userId, int until) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("type", "user_silence");
        node.put("user_id", userId);
        node.put("until", until);
        return node.toString();
    }

    public static String encodeServerAlert(String message) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("type", "server_alert");
        node.put("message", message == null ? "" : message);
        return node.toString();
    }

    public static String encodeChatMessage(String channel, int userId, String username, String message) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("type", "chat_message");
        node.put("source", SOURCE);
        node.put("channel", channel);
        node.put("user_id", userId);
        node.put("username", username == null ? "" : username);
        node.put("message", message == null ? "" : message);
        return node.toString();
    }

    /** Who only plays osu!(lazer) never logs in here, where the country is looked up otherwise. */
    private static void learnCountry(int userId, String ip) {
        UserEntity user = userId <= 0 || ip.isBlank() ? null : UserRepository.findById(userId);
        if (user == null || !"xx".equalsIgnoreCase(user.getCountry())) {
            return;
        }
        String country = GeoLocation.countryOf(ip);
        if (!country.equals("xx")) {
            user.setCountry(country);
            UserRepository.save(user);
            logger.info("User <{}> plays from <{}>", userId, country);
        }
    }

    public static JsonNode parseEvent(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }
}
