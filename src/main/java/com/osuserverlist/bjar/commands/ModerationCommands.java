package com.osuserverlist.bjar.commands;

import java.util.Arrays;

import com.osuserverlist.bjar.models.database.UserEntity;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.main.Commands.BanchoCommand;
import com.osuserverlist.bjar.modules.main.Commands.BanchoCommandHandler;
import com.osuserverlist.bjar.modules.main.Commands.CommandCategory;
import com.osuserverlist.bjar.modules.main.Commands.Session;
import com.osuserverlist.bjar.modules.util.Validation;
import com.osuserverlist.bjar.repos.UserRepository;

public class ModerationCommands extends BanchoCommandHandler {

    private static final String RESTRICTION_USAGE = "Usage: !restriction <add|remove> <username> <reason>";
    private static final String SILENCE_ADD_USAGE = "Usage: !silence add <username> <duration> <reason> (duration e.g. 30s, 10m, 2h, 1d, 1w)";
    private static final String SILENCE_REMOVE_USAGE = "Usage: !silence remove <username> <reason>";

    @BanchoCommand(
            name = "!restriction",
            category = CommandCategory.MODERATION,
            description = "Restrict or unrestrict a player",
            requiredPrivileges = Privileges.MODERATOR
    )
    public void restriction(Player sender, Session session, String[] args) {
        if (args.length == 0) {
            session.sendAnswer(RESTRICTION_USAGE);
            return;
        }

        String subCommand = args[0].toLowerCase();
        String[] remainingArgs = Arrays.copyOfRange(args, 1, args.length);

        switch (subCommand) {
            case "add":
                handleRestriction(sender, session, remainingArgs, true);
                break;
            case "remove":
                handleRestriction(sender, session, remainingArgs, false);
                break;
            default:
                session.sendAnswer(RESTRICTION_USAGE);
        }
    }

    @BanchoCommand(
            name = "!silence",
            category = CommandCategory.MODERATION,
            description = "Silence or unsilence a player",
            requiredPrivileges = Privileges.MODERATOR
    )
    public void silence(Player sender, Session session, String[] args) {
        if (args.length == 0) {
            session.sendAnswer(SILENCE_ADD_USAGE);
            return;
        }

        String subCommand = args[0].toLowerCase();
        String[] remainingArgs = Arrays.copyOfRange(args, 1, args.length);

        switch (subCommand) {
            case "add":
                handleSilence(sender, session, remainingArgs, true);
                break;
            case "remove":
                handleSilence(sender, session, remainingArgs, false);
                break;
            default:
                session.sendAnswer(subCommand.equals("add") ? SILENCE_ADD_USAGE : SILENCE_REMOVE_USAGE);
        }
    }

    @BanchoCommand(
            name = "!kick",
            category = CommandCategory.MODERATION,
            description = "Kick a player from the server",
            requiredPrivileges = Privileges.MODERATOR
    )
    public void kick(Player sender, Session session, String[] args) {
        if (args.length == 0) {
            session.sendAnswer("Usage: !kick <username>");
            return;
        }

        String username = args[0];
        Player targetPlayer = session.server.playerManager.getByUsername(username);

        if (targetPlayer == null) {
            session.sendAnswer("Player not found: " + username);
            return;
        }

        logger.info("Player {} has been kicked by {}", targetPlayer, sender);

        session.server.playerManager.disconnect(targetPlayer);
        session.sendAnswer("Player " + username + " has been kicked from the server.");
    }

    private void handleRestriction(Player sender, Session session, String[] args, boolean restrict) {
        if (args.length < 2) {
            session.sendAnswer(RESTRICTION_USAGE);
            return;
        }

        String username = args[0];
        String reason = Validation.joinReason(args, 1);

        if (!Validation.isValidReason(session, reason)) {
            return;
        }

        UserEntity user = UserRepository.findByName(username);
        if (user == null) {
            session.sendAnswer("Player not found: " + username);
            return;
        }

        int targetId = user.getId();
        boolean ok = restrict
                ? AdminActions.restrict(sender.getId(), targetId, reason)
                : AdminActions.unrestrict(sender.getId(), targetId, reason);
        if (!ok) {
            session.sendAnswer("Player not found: " + username);
            return;
        }

        session.sendAnswer(restrict
                ? "Successfully restricted " + username + " for: " + reason
                : "Successfully unrestricted " + username + " for: " + reason);

        if (!restrict) {
            String notice = session.server.plugins.unrestrictNotice(targetId, username);
            if (notice != null) {
                session.sendAnswer(notice);
            }
        }
    }

    private void handleSilence(Player sender, Session session, String[] args, boolean silence) {
        String usage = silence ? SILENCE_ADD_USAGE : SILENCE_REMOVE_USAGE;
        int minArgs = silence ? 3 : 2;

        if (args.length < minArgs) {
            session.sendAnswer(usage);
            return;
        }

        String username = args[0];
        int durationSeconds = 0;
        String reason;

        if (silence) {
            try {
                durationSeconds = Validation.parseDuration(args[1]);
            } catch (IllegalArgumentException e) {
                session.sendAnswer("Invalid duration: " + args[1] + " (expected format like 30s, 10m, 2h, 1d)");
                return;
            }
            reason = Validation.joinReason(args, 2);
        } else {
            reason = Validation.joinReason(args, 1);
        }

        if (!Validation.isValidReason(session, reason)) {
            return;
        }

        UserEntity user = UserRepository.findByName(username);
        if (user == null) {
            session.sendAnswer("Player not found: " + username);
            return;
        }

        if (silence) {
            AdminActions.silence(sender.getId(), user.getId(), durationSeconds, reason);
            session.sendAnswer("Successfully silenced " + username + " for " + Validation.formatDuration(durationSeconds) + ": " + reason);
        } else {
            AdminActions.unsilence(sender.getId(), user.getId(), reason);
            session.sendAnswer("Successfully unsilenced " + username + " for: " + reason);
        }
    }
}
