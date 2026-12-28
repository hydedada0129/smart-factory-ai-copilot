/*
 * Responsibility: the health endpoint answers without a login and never says why something is down.
 */
package com.smartfactory.health;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "smartfactory.demo.enabled=false")
@AutoConfigureMockMvc
class HealthControllerTest {

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private HealthService service;

    @Test
    void up() throws Exception {
        when(service.isUp()).thenReturn(true);
        mvc.perform(get("/api/health")).andExpect(status().isOk())
                .andExpect(content().string("{\"status\":\"UP\"}"));
    }

    @Test
    void down() throws Exception {
        when(service.isUp()).thenReturn(false);
        mvc.perform(get("/api/health")).andExpect(status().isServiceUnavailable())
                .andExpect(content().string("{\"status\":\"DOWN\"}"));
    }
}
