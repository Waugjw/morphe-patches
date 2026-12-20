package app.morphe.extension.music.patches.smartdownloads;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class NativeConditionsTest {
    @Test public void allCombinationsOfWifiIdleChargingAndBattery() {
        for (int options = 0; options < 16; options++) {
            for (int state = 0; state < 16; state++) {
                boolean allowed = true;
                for (int bit : new int[]{1, 2, 4, 8}) {
                    if ((options & bit) != 0 && (state & bit) == 0) allowed = false;
                }
                assertEquals(allowed, NativeConditions.permits(options, state));
            }
        }
    }
}
