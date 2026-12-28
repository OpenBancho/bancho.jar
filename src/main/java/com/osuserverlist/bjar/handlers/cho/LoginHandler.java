package com.osuserverlist.bjar.handlers.cho;

import java.util.ArrayList;
import java.util.List;

import org.bouncycastle.crypto.generators.OpenBSDBCrypt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.modules.account.EmailVerification;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.ConfigModels.ServerConfiguration.WelcomeMessage;
import com.osuserverlist.bjar.models.database.StatsEntity;
import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.essentials.ModeStats;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.LoginResponse;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.account.ClientExclusivity;
import com.osuserverlist.bjar.modules.account.RegistrationService;
import com.osuserverlist.bjar.modules.account.TotpService;
import com.osuserverlist.bjar.modules.account.TwoFactorService;
import com.osuserverlist.bjar.modules.main.Application.BuildInfo;
import com.osuserverlist.bjar.modules.main.GeoLocation;
import com.osuserverlist.bjar.modules.main.GeoLocation.Country;
import com.osuserverlist.bjar.modules.main.GeoLocation.GeoResponse;
import com.osuserverlist.bjar.modules.osu.ClientVersions;
import com.osuserverlist.bjar.modules.osu.OsuVersionParser;
import com.osuserverlist.bjar.modules.packets.BanchoPacketWriter;
import com.osuserverlist.bjar.modules.packets.ServerPacketEngine;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelAutojoinPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelInfoEndPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelInfoPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.ChannelJoinSuccessPacket;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.SendMessagePacket;
import com.osuserverlist.bjar.packets.server.LoginServerPackets.LoginReplyPacket;
import com.osuserverlist.bjar.packets.server.LoginServerPackets.MenuIconPacket;
import com.osuserverlist.bjar.packets.server.LoginServerPackets.PrivilegesPacket;
import com.osuserverlist.bjar.packets.server.LoginServerPackets.ProtocolVersionPacket;
import com.osuserverlist.bjar.packets.server.LoginServerPackets.SilenceInfoPacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.AccountRestrictedPacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.FriendsListPacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserPresenceBundlePacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserPresencePacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserStatsPacket;
import com.osuserverlist.bjar.packets.server.UtilServerPackets.NotificationPacket;
import com.osuserverlist.bjar.repos.IngameLoginRepository;
import com.osuserverlist.bjar.repos.MailRepository;
import com.osuserverlist.bjar.repos.RelationshipRepository;
import com.osuserverlist.bjar.repos.StatsRepository;
import com.osuserverlist.bjar.repos.UserRepository;
import com.osuserverlist.bjar.plugin.OnlinePlayer;
import com.osuserverlist.bjar.plugin.api.LoginAttempt;
import com.osuserverlist.bjar.plugin.api.StableClient;

import io.ebean.DB;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

/**
 * Handles the initial Bancho login request (no {@code osu-token} header):
 * authentication, player construction, stat/channel/friend bootstrapping,
 * and all the one-time packets sent on connect.
 */
public class LoginHandler {

    private static final Logger logger = LoggerFactory.getLogger(LoginHandler.class);

    private static final String RESTRICTED_MSG = """
            Your account is currently in restricted mode.
            If you believe this is a mistake, or have waited a period
            greater than 3 months, you may appeal via discord.""";

    private static final int[] STATS_MODES = { 0, 1, 2, 3, 4, 5, 6, 7, 8 };

    private static final int LOGIN_FAILED = -1;

    /**
     * Failed logins per 15 minutes: 30 per address (players share addresses behind a NAT), 10 per account. The one of the
     * account does not hold for addresses the player has been online from before, which only have their own 10. Otherwise
     * anybody could lock a player out with wrong passwords.
     */
    private static final com.osuserverlist.bjar.modules.util.RateLimiter IP_LIMIT =
            new com.osuserverlist.bjar.modules.util.RateLimiter(30, 15 * 60_000L);
    private static final com.osuserverlist.bjar.modules.util.RateLimiter USER_LIMIT =
            new com.osuserverlist.bjar.modules.util.RateLimiter(10, 15 * 60_000L);

    /**
     * Sends the client into its own account verification flow: it opens
     * {@code osu.<domain>/client-verifications/create?ch=<client hash>} in the player's browser
     * and returns to the login screen. That address is built into the client, so this is how a
     * player with two factor authentication is asked for a code without the client having to
     * know anything about us.
     */
    private static final int VERIFICATION_REQUIRED = -8;

    public void handle(Context ctx) {
        LoginResponse loginResponse = LoginResponse.parse(ctx);

        if (loginResponse == null || !loginResponse.isSuccess()) {
            sendLoginFailure(ctx, LOGIN_FAILED);
            return;
        }

        String loginIp = com.osuserverlist.bjar.modules.util.ClientIp.of(ctx);
        String safeName = RegistrationService.safeNameOf(loginResponse.getUsername().trim());
        String accountKey = "user:" + safeName;
        String accountHereKey = accountKey + "|" + loginIp;

        if (IP_LIMIT.isBlocked("ip:" + loginIp) || USER_LIMIT.isBlocked(accountHereKey)
                || (USER_LIMIT.isBlocked(accountKey) && !IngameLoginRepository.isKnownAddress(safeName, loginResponse.getIp()))) {
            logger.warn("Login rate limit hit: user <{}> ip <{}>", loginResponse.getUsername(), loginIp);
            sendLoginRefusal(ctx, "Too many failed login attempts. Try again in 15 minutes.");
            return;
        }

        Server server = App.server;

        UserEntity userEntity = authenticate(loginResponse);
        if (userEntity == null) {
            IP_LIMIT.record("ip:" + loginIp);
            USER_LIMIT.record(accountKey);
            USER_LIMIT.record(accountHereKey);
            sendLoginFailure(ctx, LOGIN_FAILED);
            return;
        }
        USER_LIMIT.reset(accountKey);
        USER_LIMIT.reset(accountHereKey);

        if (EmailVerification.blocks(userEntity)) {
            EmailVerification.sendLink(userEntity);
            sendLoginRefusal(ctx, EmailVerification.message(userEntity));
            return;
        }

        String versionRefusal = ClientVersions.refusal(loginResponse.getBuildName());
        if (versionRefusal != null) {
            logger.info("Login of <{}> refused: {} is too old or unknown", userEntity.getName(), loginResponse.getBuildName());
            sendLoginRefusal(ctx, versionRefusal);
            return;
        }

        StableClient client = clientOf(loginResponse);
        String refusal = server.plugins.addressRefusal(loginResponse.getIp());
        if (refusal == null) {
            refusal = server.plugins.loginRefusal(
                    new LoginAttempt(userEntity.getId(), userEntity.getName(), userEntity.getPrivileges(), client));
        }
        if (refusal != null) {
            logger.info("Login of <{}> refused by a plugin: {}", userEntity.getName(), refusal);
            sendLoginRefusal(ctx, refusal);
            return;
        }

        // One account, one game client: whoever got in first (stable or lazer) keeps the account until
        // they leave. Tournament clients open several sessions by design and are exempt.
        var requestedVersion = OsuVersionParser.parse(loginResponse.getBuildName());
        boolean requestedIsTourney = requestedVersion != null
                && requestedVersion.getStream() == OsuVersionParser.OsuStream.TOURNAMENT;

        if (!requestedIsTourney && ClientExclusivity.isLazerOnline(userEntity.getId())) {
            logger.info("Login of <{}> refused: the account is online in lazer", userEntity.getName());
            sendLoginRefusal(ctx, "This account is already online in osu!lazer. Close it and try again.");
            return;
        }

        // The password was right, which is the first factor. An account with an authenticator
        // still has to answer a code from an unfamiliar machine, and the only way to ask for one
        // is to send the client to the website - the login is refused for now and the player
        // comes back to it after verifying.
        if (requiresTwoFactor(ctx, userEntity, loginResponse)) {
            return;
        }

        GeoResponse geoLocResponse = resolveGeoLocation(userEntity, loginResponse);

        var incomingVersion = OsuVersionParser.parse(loginResponse.getBuildName());
        boolean incomingIsTourney = incomingVersion != null
                && incomingVersion.getStream() == OsuVersionParser.OsuStream.TOURNAMENT;

        disconnectExistingSession(server, userEntity, incomingIsTourney);

        Player player = buildPlayer(userEntity, loginResponse, geoLocResponse);

        // Entity is used to update the database with the player's information later, so
        // we need to set it here.
        player.setEntity(userEntity);

        player.sendPacket(new ProtocolVersionPacket());
        player.sendPacket(new LoginReplyPacket(player.getId()));
        player.sendPacket(new PrivilegesPacket(player.getClientPrivileges()));

        loadPlayerStats(player);

        player.sendPacket(new UserPresencePacket(player));
        player.sendPacket(new UserStatsPacket(player));

        joinAvailableChannels(server, player);

        player.sendPacket(new ChannelInfoEndPacket());
        player.sendPacket(new UserPresenceBundlePacket());

        server.playerManager.add(player);

        notifyOtherPlayers(server, player);

        sendWelcomeMessages(server, player);
        sendRestrictionNoticeIfNeeded(server, player);
        player.sendPacket(new MenuIconPacket());

        sendSilenceInfoIfNeeded(server, player);

        String channelName = player.getOsuVersion() != null ? player.getOsuVersion().getStream().name() : "UNKNOWN";
        logger.info("User {} logged in successfully from IP: {} Channel: {}", player, loginResponse.getIp(), channelName);

        scheduleBackgroundLoginTasks(server, player, userEntity, loginResponse);
        server.executor.submit(() -> server.plugins.loggedIn(new OnlinePlayer(player), client));

        BanchoPacketWriter writer = new BanchoPacketWriter();
        ChoHandler.handlePendingPackets(writer, player);

        ctx.header("cho-token", loginResponse.getUuid())
                .status(HttpStatus.OK)
                .contentType("application/octet-stream")
                .result(writer.getPackets());

    }

    private static StableClient clientOf(LoginResponse login) {
        return new StableClient(login.getBuildName(), login.getClientHash(), login.getIp(), login.getNetworkInterfacesHash(),
                login.getRegistryKeyHash(), login.getDiskDriveHash(), "runningunderwine".equals(login.getNetworkInterfaces()));
    }

    /**
     * Looks up the user and verifies their password. Returns {@code null}
     * (and logs a warning) if either step fails.
     */
    private UserEntity authenticate(LoginResponse loginResponse) {
        UserEntity userEntity = UserRepository.findByName(loginResponse.getUsername());
        if (userEntity == null) {
            return null;
        }

        boolean passwordMatches;
        try {
            passwordMatches = OpenBSDBCrypt.checkPassword(
                    userEntity.getPasswordHash(),
                    loginResponse.getPasswordMd5().toCharArray());
        } catch (RuntimeException e) {
            passwordMatches = false;
        }

        if (!passwordMatches) {
            logger.warn("Failed login attempt for user: {} from IP: {}",
                    loginResponse.getUsername(), loginResponse.getIp());
            return null;
        }

        return userEntity;
    }

    /**
     * Resolves the player's geo-location and backfills the user's stored
     * country if it hasn't been set yet (i.e. is still {@code XX}).
     */
    private GeoResponse resolveGeoLocation(UserEntity userEntity, LoginResponse loginResponse) {
        GeoResponse geoLocResponse = GeoLocation.getProvider().getCountryCode(loginResponse.getIp());
        if (geoLocResponse == null) {
            geoLocResponse = GeoLocation.UNKNOWN;
        }

        if (userEntity.getCountry().equalsIgnoreCase("XX")) {
            Country country = Country.getById(geoLocResponse.getCountryId());
            userEntity.setCountry(country.name().toLowerCase());
            UserRepository.save(userEntity);
        }

        return geoLocResponse;
    }

    private void disconnectExistingSession(Server server, UserEntity userEntity, boolean incomingIsTourney) {
        // Tournament clients open several concurrent sessions under a single
        // account, so a tourney login must never kick an existing session, and
        // a normal login must not kick existing tournament sessions.
        if (incomingIsTourney) {
            return;
        }

        Player existingPlayer = server.playerManager.getByFilter(
                p -> p.getId() == userEntity.getId() && !p.isTourneyClient() && !p.isBot());

        if (existingPlayer != null) {
            server.playerManager.disconnect(existingPlayer);
        }
    }

    private Player buildPlayer(UserEntity userEntity, LoginResponse loginResponse, GeoResponse geoLocResponse) {
        Player player = new Player(userEntity.getId(), false, loginResponse.getUuid());
        player.setEntity(userEntity);

        int utcOffset = 0;
        try {
            utcOffset = Integer.parseInt(loginResponse.getUtcOffset());
        } catch (NumberFormatException ignored) {
        }
        player.setTimezone(utcOffset);
        GeoResponse safeGeo = geoLocResponse != null ? geoLocResponse : GeoLocation.UNKNOWN;
        player.setCountry((short) safeGeo.getCountryId());
        player.setLongitude(safeGeo.getLongitude());
        player.setLatitude(safeGeo.getLatitude());
        player.setDisplayCityLocation(loginResponse.isDisplayCityLocation());
        player.setFriendOnlyDms(loginResponse.isFriendOnlyDms());
        player.setUsername(userEntity.getName());
        player.setServerPrivileges(userEntity.getPrivileges());
        var osuVersion = OsuVersionParser.parse(loginResponse.getBuildName());
        player.setOsuVersion(osuVersion);
        player.setTourneyClient(osuVersion != null
                && osuVersion.getStream() == OsuVersionParser.OsuStream.TOURNAMENT);

        if (!Privileges.hasAny(userEntity.getPrivileges(), Privileges.VERIFIED)) {
            player.setServerPrivileges(userEntity.getPrivileges() | Privileges.VERIFIED.getValue());
            updatePrivsSoon(player);
        }

        player.setSilenceEnd(userEntity.getSilenceEnd());
        player.setDonorEnd(userEntity.getDonorEnd());
        player.setRestricted(!Privileges.hasAny(player.getServerPrivileges(), Privileges.UNRESTRICTED));

        int clientPrivs = Privileges.addPrivilege(userEntity.getPrivileges(), Privileges.SUPPORTER);
        player.setClientPrivileges(Privileges.toClientPrivileges(clientPrivs));

        player.setApiIdent(String.format("%s|%s", player.getUsername(), loginResponse.getPasswordMd5()));

        return player;
    }

    private void updatePrivsSoon(Player player) {
        App.server.executor.submit(() -> {
            UserEntity userEntity = player.getEntity();
            userEntity.setPrivileges(player.getServerPrivileges());
            UserRepository.save(userEntity);
        });
    }

    private void sendSilenceInfoIfNeeded(Server server, Player player) {
        if (player.getSilenceEnd() > 0) {
            if (player.getSilenceEnd() > (System.currentTimeMillis() / 1000L)) {
                int silenceSecondsRemaining = (int) (player.getSilenceEnd() - (System.currentTimeMillis() / 1000L));
                player.sendPacket(new SilenceInfoPacket(silenceSecondsRemaining));
                player.sendPacket(new SendMessagePacket(server.botPlayer.getUsername(), "You are currently silenced.",
                        player.getUsername(), server.botPlayer.getId()));
            } else {
                player.sendPacket(new SilenceInfoPacket(0));
            }
        }
    }

    private void sendRestrictionNoticeIfNeeded(Server server, Player player) {
        if (Privileges.hasAny(player.getServerPrivileges(), Privileges.UNRESTRICTED)) {
            return;
        }
        player.setRestricted(true);

        player.sendPacket(new AccountRestrictedPacket());
        player.sendPacket(new SendMessagePacket(server.botPlayer.getUsername(), RESTRICTED_MSG,
                player.getUsername(), server.botPlayer.getId()));
    }

    /**
     * Queues non-critical, response-blocking work (login logging, achievement
     * loading) to run after the login response has already been sent to the
     * client, since neither is needed before the client can start playing.
     */
    private void scheduleBackgroundLoginTasks(Server server, Player player, UserEntity userEntity, LoginResponse loginResponse) {
        server.executor.submit(() -> {
            String versionDate = (player.getOsuVersion() != null && player.getOsuVersion().getDate() != null)
                    ? player.getOsuVersion().getDate().toString() : "unknown";
            String versionStream = player.getOsuVersion() != null
                    ? player.getOsuVersion().getStream().name().toLowerCase() : "unknown";
            IngameLoginRepository.log(userEntity, loginResponse.getIp(), versionDate, versionStream);
            saveClientHashes(userEntity.getId(), loginResponse);

            player.getFriends().addAll(RelationshipRepository.getFriendUsers(player.getEntity()).stream().map(UserEntity::getId).toList());
            player.getBlocks().addAll(RelationshipRepository.getBlockedUsers(player.getEntity()).stream().map(UserEntity::getId).toList());
            player.sendPacket(new FriendsListPacket(player.getFriends().stream().map(Integer::intValue).toList()));

            deliverOfflineMail(player);

            server.achievementManager.loadForPlayer(player);
        });
    }

    private static void saveClientHashes(int userId, LoginResponse loginResponse) {
        try {
            DB.sqlUpdate("""
                    INSERT INTO `client_hashes`
                        (`userid`, `osupath`, `adapters`, `uninstall_id`, `disk_serial`, `latest_time`, `occurrences`)
                    VALUES
                        (:uid, :osupath, :adapters, :uninstall, :disk, NOW(), 1)
                    ON DUPLICATE KEY UPDATE
                        `latest_time` = NOW(),
                        `occurrences` = `occurrences` + 1
                    """)
                    .setParameter("uid", userId)
                    .setParameter("osupath", trunc32(loginResponse.getExecuteableNameHash()))
                    .setParameter("adapters", trunc32(loginResponse.getNetworkInterfacesHash()))
                    .setParameter("uninstall", trunc32(loginResponse.getRegistryKeyHash()))
                    .setParameter("disk", trunc32(loginResponse.getDiskDriveHash()))
                    .execute();
        } catch (Exception e) {
            logger.warn("Could not persist client hashes for user <{}>: {}", userId, e.getMessage());
        }
    }

    private static String trunc32(String value) {
        if (value == null) {
            return "";
        }
        return value.length() > 32 ? value.substring(0, 32) : value;
    }

    private static void deliverOfflineMail(Player player) {
        try {
            List<MailRepository.UnreadMail> unread = MailRepository.findUnreadFor(player.getId());
            if (unread.isEmpty()) {
                return;
            }
            for (MailRepository.UnreadMail mail : unread) {
                player.sendPacket(new SendMessagePacket(
                        mail.senderName(), mail.message(), player.getUsername(), mail.fromId()));
            }
            MailRepository.markAllAsRead(player.getId());
        } catch (Exception e) {
            logger.warn("Could not deliver offline mail for user <{}>: {}", player.getId(), e.getMessage());
        }
    }

    private void loadPlayerStats(Player player) {
        List<StatsEntity> statsList = StatsRepository.findAllByUser(player.getId());

        boolean[] statsFound = new boolean[9];

        for (StatsEntity stats : statsList) {
            int mode = stats.getId().getMode();
            if (mode < 0 || mode >= player.getModeStats().length) {
                continue;
            }
            ModeStats modeStats = ModeStats.fromEntity(stats, mode, player);
            player.getModeStats()[mode] = modeStats;
            statsFound[mode] = true;
        }

        for (int mode : STATS_MODES) {
            if (!statsFound[mode]) {
                logger.warn("Stats not found for player ID={} mode={}", player.getId(), mode);
            }
        }
    }

    private void joinAvailableChannels(Server server, Player player) {
        server.channelManager.getAll().forEach(channel -> {
            if (!Privileges.hasMask(player.getServerPrivileges(), channel.getReadPriv()) || !channel.isVisible()) {
                return;
            }

            if (channel.isAutoJoin()) {
                player.sendPacket(new ChannelAutojoinPacket(channel.getName(), channel.getDescription(),
                        channel.getPlayerCount() + 1));
                player.sendPacket(new ChannelInfoPacket(channel.getName(), channel.getDescription(),
                        channel.getPlayerCount() + 1));
                player.sendPacket(new ChannelJoinSuccessPacket(channel.getName()));
                server.channelManager.joinChannel(channel.getName(), player);
            } else {
                player.sendPacket(new ChannelInfoPacket(channel.getName(), channel.getDescription(),
                        channel.getPlayerCount()));
            }
        });
    }

    /**
     * Sends the newly-connected player's presence to every other online,
     * non-bot player, off the request thread.
     */
    private void notifyOtherPlayers(Server server, Player player) {
        List<Player> toNotify = new ArrayList<>();

        server.playerManager.getAllSessions().forEach(p -> {
            if (p.getId() == player.getId()) {
                return;
            }
            if (p.isBot()) {
                player.sendPacket(new UserPresencePacket(p));
                return;
            }
            toNotify.add(p);
        });

        // Tournament clients and restricted players are not announced to others.
        if (player.isTourneyClient() || player.isRestricted() || toNotify.isEmpty()) {
            return;
        }

        server.executor.submit(() -> {
            for (Player p : toNotify) {
                p.sendPacket(new UserPresencePacket(player));
            }
        });
    }

    private void sendWelcomeMessages(Server server, Player player) {
        WelcomeMessage welcomeConfig = server.config.getWelcomeMessage();

        if (welcomeConfig.isNotificationEnabled()) {
            String notificationMessage = welcomeConfig.getNotificationMessage()
                    .replace("%version%", BuildInfo.VERSION);
            player.sendPacket(new NotificationPacket(notificationMessage));
        }

        if (welcomeConfig.isBotEnabled()) {
            String botMessage = welcomeConfig.getBotMessage().replace("%version%", BuildInfo.VERSION);
            player.sendPacket(new SendMessagePacket(server.botPlayer.getUsername(), botMessage,
                    player.getUsername(), server.botPlayer.getId()));
        }
    }

    /**
     * Whether this login has to be answered with the verification reply instead of a session.
     *
     * <p>True only when the account has two factor authentication switched on and this machine
     * has not answered a code for it before. Everyone else - which is everyone, until they turn
     * it on themselves in the settings - is unaffected.
     *
     * <p>When it is true the login is filed under the machine's fingerprint before the reply
     * goes out, so the page the client is about to open knows whose code it is waiting for. The
     * response is written here rather than by the caller because the caller has nothing left to
     * do either way.
     */
    /** Whether a login needs no code: 2FA is off, or this machine has answered one before. */
    public static boolean passesTwoFactor(String totpSecret, String fingerprint, boolean trusted) {
        return !TotpService.enabled(totpSecret) || (fingerprint != null && trusted);
    }

    private boolean requiresTwoFactor(Context ctx, UserEntity userEntity, LoginResponse loginResponse) {
        if (!TotpService.enabled(userEntity.getTotpSecret())) {
            return false;
        }

        String fingerprint = TwoFactorService.fingerprint(loginResponse.getClientHash());

        if (passesTwoFactor(userEntity.getTotpSecret(), fingerprint,
                TwoFactorService.isTrusted(userEntity.getId(), fingerprint))) {
            return false;
        }

        // The verification page finds a login by its client hash. Every real client sends one, so
        // a login without it is refused: letting it in would make the code optional.
        if (fingerprint == null) {
            logger.warn("Login of <{}> refused: 2FA is on and there is no client hash", userEntity.getName());
            sendLoginRefusal(ctx, "Your account uses two-factor authentication, but your client did not identify itself.");

            return true;
        }

        TwoFactorService.openChallenge(loginResponse.getClientHash(), userEntity.getId());

        logger.info("Login of <{}> from <{}> needs two factor verification",
                userEntity.getName(), loginResponse.getIp());

        sendLoginFailure(ctx, VERIFICATION_REQUIRED);

        return true;
    }

    /** Refuses the login with the generic failure reply plus a notification that tells the player why. */
    private void sendLoginRefusal(Context ctx, String message) {
        BanchoPacketWriter writer = new BanchoPacketWriter();
        writer.startPacket(ServerPacketEngine.ServerPackets.LOGIN_REPLY);
        writer.writeInt(LOGIN_FAILED);
        writer.endPacket();
        writer.startPacket(ServerPacketEngine.ServerPackets.NOTIFICATION);
        writer.writeString(message);
        writer.endPacket();

        ctx.status(HttpStatus.OK)
                .header("cho-token", "")
                .contentType("application/octet-stream")
                .result(writer.getPackets());
    }

    private void sendLoginFailure(Context ctx, int loginState) {
        BanchoPacketWriter writer = new BanchoPacketWriter();
        writer.startPacket(ServerPacketEngine.ServerPackets.LOGIN_REPLY);
        writer.writeInt(loginState);
        writer.endPacket();

        ctx.status(HttpStatus.OK)
                .header("cho-token", "")
                .contentType("application/octet-stream")
                .result(writer.getPackets());
    }
}
