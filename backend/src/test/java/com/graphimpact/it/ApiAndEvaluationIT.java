package com.graphimpact.it;

import com.graphimpact.eval.EvaluationService;
import com.graphimpact.registry.RepositoryInfo;
import com.graphimpact.registry.RepositoryRegistryService;
import com.graphimpact.support.AbstractNeo4jIT;
import com.graphimpact.support.SampleRepositoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class ApiAndEvaluationIT extends AbstractNeo4jIT {
    @TempDir
    Path tmp;
    @Autowired
    MockMvc mvc;
    @Autowired
    RepositoryRegistryService registry;
    @Autowired
    EvaluationService evaluation;

    @Test
    void restWorkflowAndErrorHandling() throws Exception {
        SampleRepositoryBuilder.SampleRepo sample = SampleRepositoryBuilder.build(tmp.resolve("shopapp-api"));
        mvc.perform(post("/api/repositories").contentType(MediaType.APPLICATION_JSON).content("{\"path\":\"/definitely/missing\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").exists());
        mvc.perform(post("/api/repositories").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        String body = mvc.perform(post("/api/repositories").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"path\":\"" + sample.path().toString().replace("\\", "\\\\") + "\",\"name\":\"shop-api\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
        mvc.perform(get("/api/repositories/" + id + "/commits")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(12));
        mvc.perform(post("/api/repositories/" + id + "/index").contentType(MediaType.APPLICATION_JSON).content("{\"commit\":\"HEAD\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.effectiveMode").value("FULL"));
        mvc.perform(post("/api/repositories/" + id + "/impact").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baseCommit\":\"HEAD~2\",\"targetCommit\":\"HEAD~1\",\"maxDepth\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changedMethods.length()").value(2))
                .andExpect(jsonPath("$.risk.category").exists())
                .andExpect(jsonPath("$.impactedMethods[0].path").isArray());
        mvc.perform(post("/api/repositories/" + id + "/impact").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baseCommit\":\"nope\",\"targetCommit\":\"HEAD\"}"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/repositories/unknown-repo/commits")).andExpect(status().isNotFound());
        mvc.perform(post("/api/repositories/" + id + "/history/mine").contentType(MediaType.APPLICATION_JSON).content("{\"maxCommits\":50}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.commitsMined").value(12));
        mvc.perform(get("/api/repositories/" + id + "/history")).andExpect(status().isOk()).andExpect(jsonPath("$.historyAvailable").value(true));
        mvc.perform(get("/api/repositories/" + id + "/graph/stats")).andExpect(status().isOk());
        mvc.perform(post("/api/repositories/" + id + "/graph/verify")).andExpect(status().isOk()).andExpect(jsonPath("$.consistent").value(true));
        mvc.perform(get("/api/risk/model")).andExpect(status().isOk()).andExpect(jsonPath("$.model").value("weighted-heuristic-v1"));
        registry.delete(id);
    }

    @Test
    @SuppressWarnings("unchecked")
    void evaluationExperimentsProduceMeasuredResults() throws Exception {
        SampleRepositoryBuilder.SampleRepo sample = SampleRepositoryBuilder.build(tmp.resolve("shopapp-eval"));
        RepositoryInfo repo = registry.register(sample.path().toString(), "shop-eval");
        Map<String, Object> inc = evaluation.incrementalVsFull(repo, sample.commit(1), sample.commit(12), 20, true);
        Map<String, Object> s = (Map<String, Object>) inc.get("summary");
        assertEquals(11, s.get("steps"));
        assertEquals(11L, s.get("consistentSteps"));
        Map<String, Object> pred = evaluation.impactPrediction(repo, sample.commit(12), 20, 3);
        Map<String, Object> ps = (Map<String, Object>) pred.get("summary");
        assertTrue(((Number) ps.get("samples")).intValue() > 0);
        Map<String, Object> structural = (Map<String, Object>) ps.get("STRUCTURAL");
        double p = ((Number) structural.get("precision")).doubleValue();
        assertTrue(p >= 0 && p <= 1);
        registry.delete(repo.id());
    }
}
