package com.osuserverlist.bjar.server.scheduler;

import java.util.List;
import java.util.Random;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.ConfigModels.PresenceConfiguration.PresenceInfo;
import com.osuserverlist.bjar.models.essentials.Player;

public class BotPresenceTask implements Runnable {

    private static final Logger logger = LoggerFactory.getLogger(BotPresenceTask.class);

    @Override
    public void run() {
        try {
            Server server = App.server;
            List<PresenceInfo> statuses = server.config.getBotStatuses();
            if (server.botPlayer == null || statuses.isEmpty()) {
                return;
            }

            Random random = new Random();
            for (Player bot : server.playerManager.getAllSessions()) {
                if (!bot.isBot()) {
                    continue;
                }
                PresenceInfo presenceInfo = statuses.get(random.nextInt(statuses.size()));
                bot.setAction((byte)presenceInfo.getActionStatus().id);
                bot.setActionText(presenceInfo.getDetails());
            }
        } catch (Throwable t) {
            logger.error("BotPresenceTask failed", t);
        }
    }

}
