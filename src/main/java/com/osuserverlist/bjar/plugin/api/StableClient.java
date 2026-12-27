package com.osuserverlist.bjar.plugin.api;

/**
 * What the stable client says about itself and its computer when it logs in. All of it can be faked.
 *
 * @param version      the build, for example {@code b20250718.2cuttingedge}
 * @param hash         the identifiers below in one string, as the client sends it again with every score
 * @param adaptersMd5  the network adapters; under Wine a value all Wine players share
 * @param uninstallMd5 a number osu! made up when it was installed
 * @param diskMd5      the serial number of the disk; some manufacturers use the same one for every disk
 * @param wine         whether the client runs under Wine
 */
public record StableClient(String version, String hash, String ip, String adaptersMd5, String uninstallMd5, String diskMd5,
        boolean wine) {
}
