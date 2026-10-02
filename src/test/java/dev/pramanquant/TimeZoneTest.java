package dev.pramanquant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.TimeZone;
import org.junit.jupiter.api.Test;

class TimeZoneTest {

    @Test
    void appPinsTheDefaultZoneToTheCurrentIstName() throws Exception {
        Class.forName(PramanQuantApplication.class.getName()); // runs the static initialiser
        assertThat(TimeZone.getDefault().getID()).isEqualTo("Asia/Kolkata");
    }
}
