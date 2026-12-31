package com.osuserverlist.bjar.models.essentials;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.osu.Mods;
import com.osuserverlist.bjar.models.osu.match.MatchScoringType;
import com.osuserverlist.bjar.models.osu.match.MatchSpecialMode;
import com.osuserverlist.bjar.models.osu.match.MatchTeamType;
import com.osuserverlist.bjar.models.osu.match.MatchTeams;
import com.osuserverlist.bjar.models.osu.match.MatchType;
import com.osuserverlist.bjar.models.osu.match.SlotStatus;
import com.osuserverlist.bjar.modules.packets.ServerPacketEngine.ServerPacket;
import com.osuserverlist.bjar.packets.server.MultiplayerServerPackets.MatchUpdatePacket;
import com.osuserverlist.bjar.modules.multiplayer.Scrim;
import com.osuserverlist.bjar.repos.PoolRepository;

import lombok.Data;

@Data
public class Match {
    public static final int MAX_SLOTS = 16;

    MatchType matchType;
    MatchScoringType scoringType;
	MatchTeamType teamType;

    short matchId;
    boolean inProgress;

    int mods;
    int mode;

    String roomName;
    String roomPassword;
    String beatmapName;
    int beatmapId;
    String beatmapChecksum;
    int hostId;

    MatchSpecialMode specialMode;
	int seed;

    MatchSlot[] slots = new MatchSlot[MAX_SLOTS];
    /** The match of a tournament bracket this room plays, or 0. */
    int duelId;
    Set<Player> players = ConcurrentHashMap.newKeySet();
    Set<Player> referees = ConcurrentHashMap.newKeySet();
    /** Who may use the !mp commands besides the host. {@link #referees} are tournament clients, which only watch. */
    Set<Integer> refereeIds = ConcurrentHashMap.newKeySet();
    Set<Integer> bannedIds = ConcurrentHashMap.newKeySet();
    /** Who opened the room with !mp make, 0 for ordinary ones. Such a room stays open while it is empty. */
    int ownerId;

    int createdAt = (int) (System.currentTimeMillis() / 1000);
    int gameStartedAt;
    /** Id in mp_matches, once a game was finished. */
    Integer historyId;

    /** Counts the points of a best-of match, null without one. */
    Scrim scrim;
    /** The map pool the match is played with, null without one. */
    PoolRepository.Pool pool;
    /** Picks of the pool nobody may choose any more, like HD2. */
    Set<String> bannedPicks = ConcurrentHashMap.newKeySet();

    ScheduledFuture<?> loadTimeoutTask;
    ScheduledFuture<?> startTimerTask;

    /** A room without anybody in it and without a beatmap. */
    public static Match empty(String name) {
        Match match = new Match();
        match.setMatchType(MatchType.STANDARD);
        match.setScoringType(MatchScoringType.SCORE);
        match.setTeamType(MatchTeamType.HEAT_TO_HEAD);
        match.setSpecialMode(MatchSpecialMode.NONE);
        match.setRoomName(name);
        match.setRoomPassword("");
        match.setBeatmapName("");
        match.setBeatmapId(-1);
        match.setBeatmapChecksum("");
        for (int i = 0; i < MAX_SLOTS; i++) {
            match.slots[i] = new MatchSlot();
            match.slots[i].reset();
        }
        return match;
    }

    /** Makes a room out of what a client asked for. Who sits where, who is the host and what goes on is not up to the client. */
    public void prepareNew(int hostId) {
        this.hostId = hostId;
        inProgress = false;
        for (MatchSlot slot : slots) {
            boolean locked = slot.getStatus() == SlotStatus.LOCKED.byteValue;
            slot.reset();
            if (locked) {
                slot.setStatus(SlotStatus.LOCKED.byteValue);
            }
        }
        if (getFreeSlot() == null) {
            slots[0].reset();
        }
    }

    /** Gives a player the first free seat. @return false when the room is full */
    public boolean seat(Player player) {
        Integer free = getFreeSlot();
        if (free == null) {
            return false;
        }
        MatchSlot slot = slots[free];
        slot.reset();
        slot.setPlayerId(player.getId());
        slot.setStatus(SlotStatus.NOT_READY.byteValue);
        slot.setTeam(startTeam());
        players.add(player);
        return true;
    }

    /** @return false when the new slot is not free */
    public boolean move(int from, int to) {
        if (to < 0 || to >= MAX_SLOTS || slots[to].getStatus() != SlotStatus.OPEN.byteValue) {
            return false;
        }
        MatchSlot free = slots[to];
        slots[to] = slots[from];
        slots[from] = free;
        return true;
    }

    /** Opens the first slots and locks the others. Nobody loses their seat. */
    public void resize(int size) {
        for (int i = 0; i < MAX_SLOTS; i++) {
            if (slots[i].getPlayerId() == 0) {
                slots[i].setStatus(i < size ? SlotStatus.OPEN.byteValue : SlotStatus.LOCKED.byteValue);
            }
        }
    }

    public void changeTeamType(MatchTeamType type) {
        if (type == teamType) {
            return;
        }
        teamType = type;
        byte team = startTeam();
        for (MatchSlot slot : slots) {
            if (slot.getPlayerId() != 0) {
                slot.setTeam(team);
            }
        }
    }

    private byte startTeam() {
        return hasTeams() ? MatchTeams.RED.byteValue : MatchTeams.NEUTRAL.byteValue;
    }

    /**
     * Turns free mod on or off. With it only the mods that change the speed belong to the room, and all others to the players.
     * Without it the room plays with what the host had.
     */
    public void changeSpecialMode(MatchSpecialMode mode) {
        if (mode == specialMode) {
            return;
        }
        specialMode = mode;
        boolean freeMod = mode == MatchSpecialMode.FREE_MOD;
        if (!freeMod) {
            mods &= Mods.SPEED_CHANGING_MODS;
        }
        for (MatchSlot slot : slots) {
            if (slot.getPlayerId() == 0) {
                continue;
            }
            if (!freeMod && slot.getPlayerId() == hostId) {
                mods |= slot.getMods();
            }
            slot.setMods(freeMod ? mods & ~Mods.SPEED_CHANGING_MODS : 0);
        }
        if (freeMod) {
            mods &= Mods.SPEED_CHANGING_MODS;
        }
    }

    public boolean hasTeams() {
        return teamType == MatchTeamType.TEAM_VS || teamType == MatchTeamType.TAG_TEAM_VS;
    }

    /** Whether nobody is still playing. */
    public boolean isGameOver() {
        for (MatchSlot slot : slots) {
            if (slot.getStatus() == SlotStatus.PLAYING.byteValue && !slot.isFinished()) {
                return false;
            }
        }
        return true;
    }

    public String toString() {
        return String.format("<%s> (%d)", roomName, matchId);
    }

    public Integer getSlotIndex(Player player) {
        for (int i = 0; i < MAX_SLOTS; i++) {
            if (slots[i] != null && slots[i].getPlayerId() == player.getId()) {
                return i;
            }
        }
        return null;
    }

    public MatchSlot getSlot(Player player) {
        Integer slotIndex = getSlotIndex(player);
        if (slotIndex == null) return null;
        return slots[slotIndex];
    }

    public boolean isLoaded() {
        for(int i = 0; i < MAX_SLOTS; i++) {
            MatchSlot slot = slots[i];
            if(slot.getStatus() != SlotStatus.PLAYING.byteValue) continue;
            if(!slot.isLoaded()) return false;
        }
        return true;
    }

    public Integer getFreeSlot() {
        for (int i = 0; i < MAX_SLOTS; i++) {
            if(slots[i].playerId != 0) continue;
            if(slots[i].getStatus() == SlotStatus.LOCKED.value) continue;
            return i;
        }
        return null;
    }

    public void sendPacket(ServerPacket packet) {
        players.forEach(p -> p.sendPacket(packet));
        referees.forEach(p -> p.sendPacket(packet));
    }

    public void enqueUpdate() {
        Server server = App.server;

        players.forEach(p -> {
            p.sendPacket(new MatchUpdatePacket(this));
        });

        referees.forEach(p -> {
            p.sendPacket(new MatchUpdatePacket(this));
        });

        server.playerManager.getAllSessions().stream().filter(p -> p.isInLobby()).forEach(p -> {
            p.sendPacket(new MatchUpdatePacket(this));
        });
    }

}
