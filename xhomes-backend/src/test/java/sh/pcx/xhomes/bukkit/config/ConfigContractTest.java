package sh.pcx.xhomes.bukkit.config;

import java.util.List;
import java.util.Map;
import sh.pcx.xhomes.bukkit.testkit.BukkitYaml;
import sh.pcx.xhomes.common.config.ConfigMigration;
import sh.pcx.xhomes.common.config.ConfigReader;
import sh.pcx.xhomes.common.config.Settings;
import sh.pcx.xhomes.common.testkit.ConfigContract;

/** The test kit's {@link ConfigContract} for the bundled config.yml and {@link Settings}. */
class ConfigContractTest extends ConfigContract {

    @Override
    protected Map<?, ?> bundled() throws Exception {
        return BukkitYaml.toMap(BukkitYaml.resource(ConfigFiles.CONFIG));
    }

    @Override
    protected void read(ConfigReader reader) {
        Settings.read(reader);
    }

    @Override
    protected List<ConfigMigration> migrations() {
        return Settings.MIGRATIONS;
    }

    @Override
    protected int currentVersion() {
        return Settings.CONFIG_VERSION;
    }
}
