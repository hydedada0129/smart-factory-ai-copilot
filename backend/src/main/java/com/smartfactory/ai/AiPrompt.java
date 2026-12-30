/* Responsibility: the instructions for the AI (resources/ai/prompt.txt) with today's factory date filled in. */
package com.smartfactory.ai;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import com.smartfactory.common.FactoryCalendar;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public class AiPrompt {

    /** Fixed, like the codes in the seed: reading them per question would add nothing. */
    private static final String ALARM_CODES =
            "'TEMP_HIGH', 'VIB_HIGH', 'PRESSURE_LOW', 'LOAD_JAM', 'DOOR_OPEN', 'COMM_LOST'";

    private final String template;
    private final FactoryCalendar calendar;

    public AiPrompt(FactoryCalendar calendar) {
        this.calendar = calendar;
        try {
            this.template = new ClassPathResource("ai/prompt.txt").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public String instructions() {
        return template.replace("{today}", calendar.today() + ", " + calendar.today().getDayOfWeek())
                .replace("{zone}", calendar.zone().getId())
                .replace("{alarm_codes}", ALARM_CODES);
    }
}
