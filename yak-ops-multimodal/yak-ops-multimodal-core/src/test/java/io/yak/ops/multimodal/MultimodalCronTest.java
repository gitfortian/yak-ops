package io.yak.ops.multimodal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yak.ops.multimodal.support.MultimodalCron;

import java.util.Calendar;
import java.util.Date;

import org.junit.jupiter.api.Test;

class MultimodalCronTest {

    @Test
    void supportsFiveAndSixFieldExpressions() {
        Date from = new Date(1_700_000_000_000L);
        Date fiveField = MultimodalCron.next("0 2 * * *", from);
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(fiveField);
        assertTrue(fiveField.after(from));
        assertEquals(2, calendar.get(Calendar.HOUR_OF_DAY));
        assertEquals(0, calendar.get(Calendar.MINUTE));
        assertEquals(0, calendar.get(Calendar.SECOND));
        Date sixField = MultimodalCron.next("0 0 2 * * *", from);
        assertEquals(fiveField.getTime(), sixField.getTime());
    }

    @Test
    void rejectsInvalidExpressions() {
        assertThrows(IllegalArgumentException.class,
                () -> MultimodalCron.next("invalid", new Date()));
        assertThrows(IllegalArgumentException.class,
                () -> MultimodalCron.next("", new Date()));
    }
}
