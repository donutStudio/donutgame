// reject: method registerDynamicEvent(
package fixture;

import com.donutsforlife11.donutgame.api.game.GameModule;

class RawRegistration extends GameModule {
    void register() {
        registerDynamicEvent(null, null, null, null, false);
    }
}
