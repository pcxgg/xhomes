package sh.pcx.xhomes.common.service;

import java.util.UUID;
import java.util.function.IntConsumer;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.model.HomeLimits;
import sh.pcx.xhomes.common.service.DataService.SavedChange;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.StorageException;
import sh.pcx.xhomes.common.testkit.DataServiceContract;

/** The test kit's {@link DataServiceContract} for setting a home: change n is player n's home "base". */
class SetHomeContractTest extends DataServiceContract {

    static UUID player(int n) {
        return new UUID(0xc0, n);
    }

    @Override
    protected void change(DataService service, int n) {
        service.setHome(Home.create(player(n), "base", "world", n, 64, n, 0, 0, service.now()), HomeLimits.UNLIMITED);
    }

    @Override
    protected boolean cached(DataService service, int n) {
        return service.home(player(n), "base").isPresent();
    }

    @Override
    protected int stored(DataStorage storage, int n) throws StorageException {
        return (int) storage.loadHomes(player(n)).stream().filter(home -> home.name().equals("base")).count();
    }

    @Override
    protected boolean announces() {
        return true;
    }

    @Override
    protected void onSaved(DataService service, IntConsumer saved) {
        service.onChangeSaved(change -> {
            if (change instanceof SavedChange.HomeSaved home) {
                saved.accept((int) home.home().owner().getLeastSignificantBits());
            }
        });
    }
}
