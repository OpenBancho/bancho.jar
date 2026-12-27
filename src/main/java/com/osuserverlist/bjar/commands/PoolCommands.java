package com.osuserverlist.bjar.commands;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.modules.main.Commands.BanchoCommand;
import com.osuserverlist.bjar.modules.main.Commands.BanchoCommandHandler;
import com.osuserverlist.bjar.modules.main.Commands.CommandCategory;
import com.osuserverlist.bjar.modules.main.Commands.Session;
import com.osuserverlist.bjar.modules.multiplayer.Pick;
import com.osuserverlist.bjar.repos.BeatmapRepository;
import com.osuserverlist.bjar.repos.PoolRepository;
import com.osuserverlist.bjar.repos.PoolRepository.Entry;
import com.osuserverlist.bjar.repos.PoolRepository.Pool;

/** Makes the map pools of tournaments. The staff panel can do the same. */
@BanchoCommand(name = "!pool", category = CommandCategory.GENERAL, description = "Map pools of tournaments.", isHidden = true)
public class PoolCommands extends BanchoCommandHandler {

    private static final String USAGE = "Usage: !pool create <name> | delete <name> | add <name> <pick> [beatmap id] | remove <name> <pick>"
            + " | release <name> | hide <name> | info <name> | list";

    @Override
    public void handle(Player sender, Session session, String[] args) {
        if (!PoolRepository.mayManage(sender.getServerPrivileges())) {
            session.sendAnswer("Only tournament managers can do that.");
            return;
        }
        String command = args.length == 0 ? "" : args[0].toLowerCase();
        String[] rest = args.length == 0 ? args : Arrays.copyOfRange(args, 1, args.length);
        if (command.equals("list")) {
            List<Pool> pools = PoolRepository.all(true);
            session.sendAnswer(pools.isEmpty() ? "There are no pools yet. Make one with !pool create <name>"
                    : "Pools: " + pools.stream().map(pool -> pool.name() + " (" + pool.maps() + (pool.released() ? "" : ", secret") + ")").collect(Collectors.joining(", ")));
        } else if (command.equals("create")) {
            create(sender, session, String.join(" ", rest).trim());
        } else if (command.equals("add")) {
            add(sender, session, rest);
        } else if (command.equals("remove") && rest.length >= 2) {
            Pick pick = Pick.parse(rest[rest.length - 1]);
            Pool pool = pool(session, String.join(" ", Arrays.copyOf(rest, rest.length - 1)));
            if (pool != null) {
                session.sendAnswer(pick != null && PoolRepository.remove(pool.id(), pick) ? "Removed " + pick + " from " + pool.name() + "."
                        : "The pool has no " + rest[rest.length - 1] + ".");
            }
        } else if (List.of("delete", "release", "hide", "info").contains(command) && rest.length > 0) {
            Pool pool = pool(session, String.join(" ", rest));
            if (pool != null) {
                change(session, command, pool);
            }
        } else {
            session.sendAnswer(USAGE);
        }
    }

    private static Pool pool(Session session, String name) {
        Pool pool = PoolRepository.find(name);
        if (pool == null) {
            session.sendAnswer("There is no pool called " + name + ". !pool list shows them all.");
        }
        return pool;
    }

    private static void create(Player sender, Session session, String name) {
        String problem = PoolRepository.nameProblem(name, 0);
        if (problem != null) {
            session.sendAnswer(problem);
            return;
        }
        PoolRepository.create(sender.getId(), name, "");
        session.sendAnswer("Created " + name + ". It is secret until you type !pool release " + name);
    }

    private static void change(Session session, String command, Pool pool) {
        switch (command) {
            case "delete" -> {
                PoolRepository.delete(pool.id());
                session.sendAnswer("Deleted " + pool.name() + ".");
            }
            case "release", "hide" -> {
                PoolRepository.release(pool.id(), command.equals("release"));
                session.sendAnswer(command.equals("release") ? "Everybody can see " + pool.name() + " now." : pool.name() + " is secret again.");
            }
            default -> session.sendAnswer(pool.name() + (pool.released() ? "" : " (secret)") + ": " + (pool.maps() == 0 ? "no beatmaps yet"
                    : PoolRepository.maps(pool.id()).stream().map(PoolCommands::describe).collect(Collectors.joining("\n", "\n", ""))));
        }
    }

    private static String describe(Entry entry) {
        BeatmapEntity beatmap = BeatmapRepository.findById(entry.mapId());
        return entry.pick() + ": " + (beatmap == null ? "beatmap " + entry.mapId() : beatmap.toEmbed());
    }

    /** {@code add <name> <pick> [beatmap id]}; without an id it is the beatmap of the last /np. */
    private static void add(Player sender, Session session, String[] args) {
        boolean withId = args.length >= 3 && args[args.length - 1].matches("\\d{1,9}");
        int name = args.length - (withId ? 2 : 1);
        Pick pick = name >= 1 ? Pick.parse(args[name]) : null;
        if (pick == null) {
            session.sendAnswer("Usage: !pool add <name> <pick like NM1, HD2 or TB1> [beatmap id]. Without an id it takes the beatmap of your last /np.");
            return;
        }
        long mapId = withId ? Long.parseLong(args[args.length - 1]) : sender.getLastNpBeatmapId();
        if (mapId == 0) {
            session.sendAnswer("Type /np with the beatmap first, or add its id at the end.");
            return;
        }
        Pool pool = pool(session, String.join(" ", Arrays.copyOf(args, name)));
        if (pool == null) {
            return;
        }
        BeatmapEntity beatmap = session.server.osuAPIHandler.getBeatmapById(mapId);
        if (beatmap == null) {
            session.sendAnswer("Beatmap not found: " + mapId);
            return;
        }
        String problem = PoolRepository.add(pool.id(), pick, (int) mapId);
        session.sendAnswer(problem != null ? problem : "Added " + beatmap.toEmbed() + " to " + pool.name() + " as " + pick + ".");
    }
}
