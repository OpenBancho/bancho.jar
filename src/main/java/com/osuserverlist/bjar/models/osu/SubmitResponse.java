package com.osuserverlist.bjar.models.osu;

import java.util.Base64;
import java.util.Base64.Decoder;

import io.javalin.http.Context;
import lombok.Data;

@Data
public class SubmitResponse {
    private static Decoder decoder = Base64.getDecoder();
    private String token;
    private boolean exitedOut;
    private int failTime;
    private String updatedBeatmapHash;
    private String storyboardMd5;
    private String uniqueIds;
    private int scoreTime;
    private String osuVersion;
    private byte[] visualSettings;
    private byte[] iv;
    private byte[] clientHash;
    private byte[] scoreEncrypted;

    public static SubmitResponse fromContext(Context ctx) {
        SubmitResponse submitResponse = new SubmitResponse();
        submitResponse.setToken(ctx.formParam("token"));
        submitResponse.setExitedOut(Boolean.parseBoolean(ctx.formParam("x")));
        submitResponse.setFailTime(number(ctx.formParam("ft")));
        submitResponse.setUpdatedBeatmapHash(ctx.formParam("bmk"));
        submitResponse.setStoryboardMd5(ctx.formParam("sbk"));
        submitResponse.setUniqueIds(ctx.formParam("c1"));
        submitResponse.setScoreTime(number(ctx.formParam("st")));
        submitResponse.setOsuVersion(ctx.formParam("osuver"));

        submitResponse.setVisualSettings(bytes(ctx.formParam("fs")));
        submitResponse.setIv(decoder.decode(ctx.formParam("iv")));
        submitResponse.setClientHash(bytes(ctx.formParam("s")));
        submitResponse.setScoreEncrypted(decoder.decode(ctx.formParam("score")));

        return submitResponse;
    }

    /** 0 when it is missing: a version of osu! from 2020 does not send how long the play took. */
    static int number(String value) {
        try {
            return value == null ? 0 : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Empty when it is missing or unreadable, for the fields a score can do without. */
    static byte[] bytes(String value) {
        try {
            return value == null ? new byte[0] : decoder.decode(value);
        } catch (IllegalArgumentException e) {
            return new byte[0];
        }
    }
}
