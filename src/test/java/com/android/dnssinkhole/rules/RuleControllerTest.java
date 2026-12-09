package com.android.dnssinkhole.rules;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(RuleController.class)
class RuleControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private DomainRuleService domainRuleService;

    @Test
    void listsRules() throws Exception {
        when(domainRuleService.findAll())
                .thenReturn(List.of(
                        new DomainRule("ads.example.com", RuleType.BLOCK),
                        new DomainRule("cdn.example.com", RuleType.ALLOW)));

        mvc.perform(get("/api/rules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].domain").value("ads.example.com"))
                .andExpect(jsonPath("$[0].type").value("BLOCK"))
                .andExpect(jsonPath("$[1].type").value("ALLOW"));
    }

    @Test
    void blockReturnsSavedRule() throws Exception {
        when(domainRuleService.blockDomain("Ads.Example.com"))
                .thenReturn(new DomainRule("ads.example.com", RuleType.BLOCK));

        mvc.perform(post("/api/rules/block")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {"domain": "Ads.Example.com"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.domain").value("ads.example.com"))
                .andExpect(jsonPath("$.type").value("BLOCK"))
                .andExpect(jsonPath("$.version").doesNotExist());
    }

    @Test
    void allowReturnsSavedRule() throws Exception {
        when(domainRuleService.allowDomain("cdn.example.com"))
                .thenReturn(new DomainRule("cdn.example.com", RuleType.ALLOW));

        mvc.perform(post("/api/rules/allow")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {"domain": "cdn.example.com"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("ALLOW"));
    }

    @Test
    void blankDomainIsRejectedBeforeReachingTheService() throws Exception {
        mvc.perform(post("/api/rules/block")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {"domain": "  "}"""))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(domainRuleService);
    }

    @Test
    void missingBodyIsBadRequest() throws Exception {
        mvc.perform(post("/api/rules/block").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }

    @Test
    void invalidDomainIsBadRequestWithProblemDetail() throws Exception {
        when(domainRuleService.blockDomain("not a domain")).thenThrow(new InvalidDomainException("not a domain"));

        mvc.perform(post("/api/rules/block")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {"domain": "not a domain"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Not a valid domain name: not a domain"));
    }

    @Test
    void deleteReturnsNoContent() throws Exception {
        mvc.perform(delete("/api/rules/1")).andExpect(status().isNoContent());
    }

    @Test
    void deletingUnknownRuleIsNotFound() throws Exception {
        doThrow(new RuleNotFoundException(99L)).when(domainRuleService).delete(99L);

        mvc.perform(delete("/api/rules/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No rule with id 99"));
    }

    @Test
    void nonNumericIdIsBadRequest() throws Exception {
        mvc.perform(delete("/api/rules/abc")).andExpect(status().isBadRequest());
    }

    @Test
    void concurrentWriteIsConflict() throws Exception {
        when(domainRuleService.blockDomain("ads.example.com"))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        mvc.perform(post("/api/rules/block")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {"domain": "ads.example.com"}"""))
                .andExpect(status().isConflict());
    }

    @Test
    void unexpectedErrorIsInternalServerErrorWithoutLeakingDetails() throws Exception {
        when(domainRuleService.findAll()).thenThrow(new IllegalStateException("secret internals"));

        mvc.perform(get("/api/rules"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred."));
    }
}
