package com.osuserverlist.bjar.models.database;

import jakarta.persistence.*;
import lombok.Data;

@Data
@Entity
@Table(name = "users")
public class UserEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Integer id;

    @Column(name = "name", length = 32, nullable = false)
    private String name;

    @Column(name = "safe_name", length = 32, nullable = false)
    private String safeName;

    @Column(name = "email", length = 254, nullable = false)
    private String email;

    /** False only for a new account that still has to open the link of its verification mail. */
    @Column(name = "email_verified", nullable = false)
    private Boolean emailVerified = true;

    @Column(name = "priv", nullable = false)
    private Integer privileges = 1;

    @Column(name = "pw_bcrypt", length = 60, nullable = false)
    private String passwordHash;

    /**
     * Base32 secret of the account's authenticator app, or {@code null} when two factor
     * authentication is off. Its presence is what "2FA is on" means; there is no second flag to
     * disagree with.
     */
    @Column(name = "totp_secret", length = 64)
    private String totpSecret;

    @Column(name = "country", length = 2, nullable = false)
    private String country = "xx";

    @Column(name = "silence_end")
    private Integer silenceEnd = 0;

    @Column(name = "donor_end")
    private Integer donorEnd = 0;

    @Column(name = "creation_time")
    private Integer creationTime = 0;

    @Column(name = "latest_activity")
    private Integer latestActivity = 0;

    @Column(name = "clan_id")
    private Integer clanId = 0;

    /** 1 member, 2 officer, 3 owner, 0 without a clan. */
    @Column(name = "clan_priv")
    private Integer clanPriv = 0;

    @Column(name = "preferred_mode")
    private Integer preferredMode = 0;

    @Column(name = "play_style")
    private Integer playStyle = 0;

    @Column(name = "custom_badge_name", length = 16)
    private String customBadgeName;

    @Column(name = "custom_badge_icon", length = 64)
    private String customBadgeIcon;

    /** Path of the uploaded profile cover, written by the banner upload route. */
    @Column(name = "custom_banner", length = 64)
    private String customBanner;

    /** Path of the uploaded profile page background, written by the background upload route. */
    @Column(name = "custom_background", length = 64)
    private String customBackground;

    /** Accent colour of the profile page as #rrggbb, chosen in the site settings. */
    @Column(name = "profile_color", length = 7)
    private String profileColor;

    /** Colour of the panels and surfaces of the profile page as #rrggbb. */
    @Column(name = "profile_color_secondary", length = 7)
    private String profileColorSecondary;

    @Column(name = "userpage_content", length = 2048)
    private String userpageContent;

    /** What a player tells about themselves; shown on the website and on the profile in osu!(lazer). Never null, empty when not told. */
    @Column(name = "location", length = 100, nullable = false)
    private String location = "";

    @Column(name = "interests", length = 100, nullable = false)
    private String interests = "";

    @Column(name = "occupation", length = 100, nullable = false)
    private String occupation = "";

    @Column(name = "twitter", length = 100, nullable = false)
    private String twitter = "";

    @Column(name = "discord", length = 100, nullable = false)
    private String discord = "";

    /** With http:// or https://. */
    @Column(name = "website", length = 100, nullable = false)
    private String website = "";

    @Column(name = "api_key", length = 36)
    private String apiKey;

    /** SHA-256 hash of the account's IRC token for 2FA accounts. */
    @Column(name = "irc_token", length = 128)
    private String ircToken;
}
