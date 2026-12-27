package com.osuserverlist.bjar.server.scheduler;

import java.util.List;
import java.util.Random;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.ConfigModels.PresenceConfiguration.PresenceInfo;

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
            PresenceInfo presenceInfo = statuses.get(random.nextInt(statuses.size()));
            server.botPlayer.setAction((byte)presenceInfo.getActionStatus().id);
            server.botPlayer.setActionText(presenceInfo.getDetails());
        } catch (Throwable t) {
            logger.error("BotPresenceTask failed", t);
        }
    }

}
