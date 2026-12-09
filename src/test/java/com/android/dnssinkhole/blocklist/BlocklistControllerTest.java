package com.android.dnssinkhole.blocklist;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(BlocklistController.class)
class BlocklistControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private BlocklistService blocklistService;

    @Test
    void checkReportsBlockedDomain() throws Exception {
        when(blocklistService.isBlocked("ads.example.com")).thenReturn(true);

        mvc.perform(get("/api/blocklist/check").param("domain", "ads.example.com"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.domain").value("ads.example.com"))
                .andExpect(jsonPath("$.blocked").value(true));
    }

    @Test
    void checkReportsAllowedDomain() throws Exception {
        when(blocklistService.isBlocked("example.com")).thenReturn(false);

        mvc.perform(get("/api/blocklist/check").param("domain", "example.com"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.blocked").value(false));
    }

    @Test
    void checkWithoutDomainIsBadRequest() throws Exception {
        mvc.perform(get("/api/blocklist/check")).andExpect(status().isBadRequest());
    }

    @Test
    void reloadReturnsNewListSize() throws Exception {
        when(blocklistService.reloadStaticList()).thenReturn(42);

        mvc.perform(post("/api/blocklist/reload"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.staticBlocklistSize").value(42));
    }

    @Test
    void reloadRequiresPost() throws Exception {
        mvc.perform(get("/api/blocklist/reload")).andExpect(status().isMethodNotAllowed());
    }
}
