package com.osuserverlist.bjar.server.scheudler;

import java.util.Random;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.models.ConfigModels.PresenceConfiguration;
import com.osuserverlist.bjar.models.ConfigModels.PresenceConfiguration.PresenceInfo;

public class BotPresenceTask implements Runnable {

    private static final Logger logger = LoggerFactory.getLogger(BotPresenceTask.class);
    private final PresenceConfiguration config = PresenceConfiguration.load();

    @Override
    public void run() {
        try {
            Server server = App.server;
            if (server.botPlayer == null || config.getPresenceInfos().isEmpty()) {
                return;
            }

            Random random = new Random();
            PresenceInfo presenceInfo = config.getPresenceInfos().get(random.nextInt(config.getPresenceInfos().size()));
            server.botPlayer.setAction((byte)presenceInfo.getActionStatus().id);
            server.botPlayer.setActionText(presenceInfo.getDetails());
        } catch (Throwable t) {
            logger.error("BotPresenceTask failed", t);
        }
    }

}
