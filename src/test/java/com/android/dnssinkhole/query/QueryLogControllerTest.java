package com.android.dnssinkhole.query;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(QueryLogController.class)
class QueryLogControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private QueryLogService queryLogService;

    @Test
    void returnsRecentQueries() throws Exception {
        when(queryLogService.recent())
                .thenReturn(List.of(
                        new QueryLog("ads.example.com", "192.168.1.20", true),
                        new QueryLog("example.com", "192.168.1.21", false)));

        mvc.perform(get("/api/logs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].domain").value("ads.example.com"))
                .andExpect(jsonPath("$[0].clientIp").value("192.168.1.20"))
                .andExpect(jsonPath("$[0].blocked").value(true))
                .andExpect(jsonPath("$[0].timestamp").isNotEmpty())
                .andExpect(jsonPath("$[1].blocked").value(false));
    }

    @Test
    void emptyLogIsEmptyArray() throws Exception {
        when(queryLogService.recent()).thenReturn(List.of());

        mvc.perform(get("/api/logs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }
}
