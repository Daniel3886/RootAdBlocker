package com.android.dnssinkhole.stats;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.android.dnssinkhole.blocklist.BlocklistService;
import com.android.dnssinkhole.query.QueryLogService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(StatsController.class)
class StatsControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private BlocklistService blocklistService;

    @MockitoBean
    private QueryLogService queryLogService;

    @Test
    void combinesBlocklistSizeAndQueryCounts() throws Exception {
        when(blocklistService.staticListSize()).thenReturn(120_000);
        when(queryLogService.totalQueries()).thenReturn(500L);
        when(queryLogService.blockedQueries()).thenReturn(75L);

        mvc.perform(get("/api/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.staticBlocklistSize").value(120_000))
                .andExpect(jsonPath("$.totalQueriesLogged").value(500))
                .andExpect(jsonPath("$.totalBlocked").value(75));
    }
}
