/*
 * Responsibility: a range with too many points is refused, not silently shortened.
 */
package com.smartfactory.measurement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;

import org.junit.jupiter.api.Test;

import com.smartfactory.common.FactoryCalendar;
import com.smartfactory.common.error.ApiException;
import com.smartfactory.equipment.Equipment;
import com.smartfactory.equipment.EquipmentService;
import com.smartfactory.measurement.MeasurementRepository.Point;

class MeasurementServiceTest {

    private final MeasurementRepository repository = mock();
    private final EquipmentService equipment = mock();
    private final MeasurementService service = new MeasurementService(repository, equipment,
            new FactoryCalendar(ZoneId.of("Asia/Taipei"), Clock.systemUTC()));

    @Test
    void refusesMoreThanTheMaximum() {
        when(equipment.require(1)).thenReturn(
                new Equipment(1, "X-01", "X", "ETCH", "A", BigDecimal.TEN, BigDecimal.ONE, null, null));
        Point point = new Point(Instant.EPOCH, BigDecimal.ONE, BigDecimal.ONE);

        when(repository.find(anyLong(), any(), anyInt()))
                .thenReturn(Collections.nCopies(MeasurementService.MAX_POINTS, point));
        assertThat(service.trend(1, null, null).points()).hasSize(MeasurementService.MAX_POINTS);

        when(repository.find(anyLong(), any(), anyInt()))
                .thenReturn(Collections.nCopies(MeasurementService.MAX_POINTS + 1, point));
        assertThatThrownBy(() -> service.trend(1, null, null)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo("TOO_MANY_POINTS"));
    }
}
