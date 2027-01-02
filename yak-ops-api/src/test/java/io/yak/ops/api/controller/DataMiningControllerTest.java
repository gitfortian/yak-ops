package io.yak.ops.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yak.ops.api.enums.Status;
import io.yak.ops.api.utils.Result;
import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.Project;
import io.yak.ops.dao.repository.DataSourceDao;
import io.yak.ops.dao.repository.ProjectDao;
import io.yak.ops.dao.repository.ScheduleDao;
import io.yak.ops.spi.enums.DbType;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

/** Full Spring/H2 HTTP contract test for data-mining endpoints. */
public class DataMiningControllerTest extends AbstractControllerTest {

    @Autowired
    private ProjectDao projectDao;

    @Autowired
    private DataSourceDao dataSourceDao;

    @Autowired
    private ScheduleDao scheduleDao;

    private long createProject(long code) {
        Project project = new Project();
        project.setCode(code);
        project.setName("mining ut project " + code);
        project.setUserId(1);
        project.setCreateTime(new Date());
        projectDao.insert(project);
        return code;
    }

    private int createDatasource(long projectCode, String name) {
        DataSource datasource = new DataSource();
        datasource.setUserId(1);
        datasource.setProjectCode(projectCode);
        datasource.setName(name);
        datasource.setType(DbType.H2);
        datasource.setConnectionParams("{}");
        datasource.setCreateTime(new Date());
        datasource.setUpdateTime(new Date());
        dataSourceDao.insert(datasource);
        return datasource.getId();
    }

    private Result<Object> parse(MvcResult result) {
        return JSONUtils.parseObject(new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8),
                new TypeReference<Result<Object>>() {
                });
    }

    @Test
    void listsBuiltInAlgorithms() throws Exception {
        long projectCode = createProject(9101L);
        MvcResult result = mockMvc.perform(get("/projects/" + projectCode + "/data-mining/algorithms")
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk())
                .andReturn();
        Result<Object> response = parse(result);
        assertThat(response.getCode()).isEqualTo(Status.SUCCESS.getCode());
        String body = JSONUtils.toJsonString(response.getData());
        assertThat(body).contains("KMEANS", "APRIORI", "LINEAR_REGRESSION", "DECISION_TREE",
                "ISOLATION_FOREST", "PYTHON");
        projectDao.deleteById(projectDao.queryByCode(projectCode).getId());
    }

    @Test
    void validateAndTaskLifecycle() throws Exception {
        long projectCode = createProject(9102L);
        int inputDatasourceId = createDatasource(projectCode, "mining_input_h2");
        int outputDatasourceId = createDatasource(projectCode, "mining_output_h2");
        String payload = "{\"name\":\"kmeans_draft\",\"algorithmCode\":\"KMEANS\","
                + "\"input\":{\"datasourceId\":" + inputDatasourceId
                + ",\"database\":\"public\",\"table\":\"source_table\","
                + "\"fieldRoles\":{\"key\":[\"id\"],\"features\":[\"x1\",\"x2\"]}},"
                + "\"params\":{\"k\":2},"
                + "\"output\":{\"datasourceId\":" + outputDatasourceId
                + ",\"database\":\"public\",\"table\":\"out_kmeans\",\"writeMode\":\"OVERWRITE\"}}";

        MvcResult validateResult = mockMvc.perform(post("/projects/" + projectCode + "/data-mining/tasks/validate")
                .header(SESSION_ID, sessionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk())
                .andReturn();
        Result<Object> validateResponse = parse(validateResult);
        assertThat(validateResponse.getCode()).isEqualTo(Status.SUCCESS.getCode());
        String validateBody = JSONUtils.toJsonString(validateResponse.getData());
        assertThat(validateBody).contains("\"valid\":true");

        MvcResult createResult = mockMvc.perform(post("/projects/" + projectCode + "/data-mining/tasks")
                .header(SESSION_ID, sessionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk())
                .andReturn();
        Result<Object> createResponse = parse(createResult);
        assertThat(createResponse.getCode()).isEqualTo(Status.SUCCESS.getCode());
        String createBody = JSONUtils.toJsonString(createResponse.getData());
        assertThat(createBody).contains("kmeans_draft", "KMEANS", "workflowDefinitionCode");
        JsonNode taskNode = JSONUtils.toJsonNode(createResponse.getData());
        long taskId = taskNode.get("id").asLong();

        MvcResult listResult = mockMvc.perform(get("/projects/" + projectCode + "/data-mining/tasks")
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk())
                .andReturn();
        Result<Object> listResponse = parse(listResult);
        assertThat(listResponse.getCode()).isEqualTo(Status.SUCCESS.getCode());
        assertThat(JSONUtils.toJsonString(listResponse.getData())).contains("kmeans_draft");

        MvcResult executionsResult = mockMvc.perform(get("/projects/" + projectCode
                + "/data-mining/executions")
                .header(SESSION_ID, sessionId)
                .param("algorithmCode", "KMEANS")
                .param("status", "FAILED")
                .param("startTime", "2026-01-01T00:00:00")
                .param("endTime", "2030-01-01T00:00:00")
                .param("pageNo", "1")
                .param("pageSize", "20"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(parse(executionsResult).getCode()).isEqualTo(Status.SUCCESS.getCode());

        MvcResult deleteResult = mockMvc.perform(delete("/projects/" + projectCode + "/data-mining/tasks/" + taskId)
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(parse(deleteResult).getCode()).isEqualTo(Status.SUCCESS.getCode());

        MvcResult emptyListResult = mockMvc.perform(get("/projects/" + projectCode + "/data-mining/tasks")
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(JSONUtils.toJsonString(parse(emptyListResult).getData())).doesNotContain("kmeans_draft");

        dataSourceDao.deleteById(inputDatasourceId);
        dataSourceDao.deleteById(outputDatasourceId);
        projectDao.deleteById(projectDao.queryByCode(projectCode).getId());
    }

    @Test
    void rejectsCrossProjectTaskAndExecutionAccess() throws Exception {
        long projectA = createProject(9104L);
        long projectB = createProject(9105L);
        int inputDatasourceId = createDatasource(projectA, "mining_cross_input");
        int outputDatasourceId = createDatasource(projectA, "mining_cross_output");
        String payload = "{\"name\":\"kmeans_cross\",\"algorithmCode\":\"KMEANS\","
                + "\"input\":{\"datasourceId\":" + inputDatasourceId
                + ",\"database\":\"public\",\"table\":\"source_table\","
                + "\"fieldRoles\":{\"key\":[\"id\"],\"features\":[\"x1\",\"x2\"]}},"
                + "\"params\":{\"k\":2},"
                + "\"output\":{\"datasourceId\":" + outputDatasourceId
                + ",\"database\":\"public\",\"tables\":{\"RESULT\":\"out_kmeans\"},"
                + "\"writeMode\":\"OVERWRITE\"}}";
        MvcResult createResult = mockMvc.perform(post("/projects/" + projectA + "/data-mining/tasks")
                .header(SESSION_ID, sessionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode taskNode = JSONUtils.toJsonNode(parse(createResult).getData());
        long taskId = taskNode.get("id").asLong();

        MvcResult crossGet = mockMvc.perform(get("/projects/" + projectB + "/data-mining/tasks/" + taskId)
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(parse(crossGet).getCode()).isNotEqualTo(Status.SUCCESS.getCode());

        MvcResult crossDelete = mockMvc.perform(delete("/projects/" + projectB + "/data-mining/tasks/" + taskId)
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(parse(crossDelete).getCode()).isNotEqualTo(Status.SUCCESS.getCode());

        MvcResult crossExecution = mockMvc.perform(get("/projects/" + projectB
                + "/data-mining/executions/mn-not-exist")
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(parse(crossExecution).getCode()).isNotEqualTo(Status.SUCCESS.getCode());

        MvcResult stillExists = mockMvc.perform(get("/projects/" + projectA + "/data-mining/tasks/" + taskId)
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(parse(stillExists).getCode()).isEqualTo(Status.SUCCESS.getCode());

        mockMvc.perform(delete("/projects/" + projectA + "/data-mining/tasks/" + taskId)
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk());
        dataSourceDao.deleteById(inputDatasourceId);
        dataSourceDao.deleteById(outputDatasourceId);
        projectDao.deleteById(projectDao.queryByCode(projectA).getId());
        projectDao.deleteById(projectDao.queryByCode(projectB).getId());
    }

    @Test
    void scheduleLifecycleFollowsHiddenWorkflow() throws Exception {
        long projectCode = createProject(9103L);
        int inputDatasourceId = createDatasource(projectCode, "mining_schedule_input");
        int outputDatasourceId = createDatasource(projectCode, "mining_schedule_output");
        String payload = "{\"name\":\"kmeans_schedule\",\"algorithmCode\":\"KMEANS\","
                + "\"input\":{\"datasourceId\":" + inputDatasourceId
                + ",\"database\":\"public\",\"table\":\"source_table\","
                + "\"fieldRoles\":{\"key\":[\"id\"],\"features\":[\"x1\",\"x2\"]}},"
                + "\"params\":{\"k\":2},"
                + "\"output\":{\"datasourceId\":" + outputDatasourceId
                + ",\"database\":\"public\",\"tables\":{\"RESULT\":\"out_kmeans\"},"
                + "\"writeMode\":\"OVERWRITE\"}}";
        MvcResult createResult = mockMvc.perform(post("/projects/" + projectCode + "/data-mining/tasks")
                .header(SESSION_ID, sessionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode taskNode = JSONUtils.toJsonNode(parse(createResult).getData());
        long taskId = taskNode.get("id").asLong();
        long workflowCode = taskNode.get("workflowDefinitionCode").asLong();

        MvcResult initial = mockMvc.perform(get("/projects/" + projectCode + "/data-mining/tasks/" + taskId
                + "/schedule")
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(parse(initial).getData()).isNull();

        String schedule = "{\"startTime\":\"2026-01-01 00:00:00\",\"endTime\":\"2030-01-01 00:00:00\","
                + "\"timezoneId\":\"Asia/Shanghai\",\"crontab\":\"0 0 3 * * ? *\","
                + "\"missedFirePolicy\":\"FIRE_ALL_MISSED\"}";
        MvcResult created = mockMvc.perform(put("/projects/" + projectCode + "/data-mining/tasks/" + taskId
                + "/schedule")
                .header(SESSION_ID, sessionId)
                .param("schedule", schedule)
                .param("enabled", "true"))
                .andExpect(status().isOk())
                .andReturn();
        Result<Object> createdResponse = parse(created);
        assertThat(createdResponse.getCode()).isEqualTo(Status.SUCCESS.getCode());
        String createdBody = JSONUtils.toJsonString(createdResponse.getData());
        assertThat(createdBody).contains("\"releaseState\":\"ONLINE\"", "\"crontab\":\"0 0 3 * * ? *\"");

        MvcResult loaded = mockMvc.perform(get("/projects/" + projectCode + "/data-mining/tasks/" + taskId
                + "/schedule")
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(JSONUtils.toJsonString(parse(loaded).getData())).contains("ONLINE", "Asia/Shanghai");

        MvcResult disabled = mockMvc.perform(put("/projects/" + projectCode + "/data-mining/tasks/" + taskId
                + "/schedule")
                .header(SESSION_ID, sessionId)
                .param("schedule", schedule)
                .param("enabled", "false"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(JSONUtils.toJsonString(parse(disabled).getData())).contains("\"releaseState\":\"OFFLINE\"");

        mockMvc.perform(delete("/projects/" + projectCode + "/data-mining/tasks/" + taskId)
                .header(SESSION_ID, sessionId))
                .andExpect(status().isOk());
        assertThat(scheduleDao.queryByWorkflowDefinitionCode(workflowCode)).isNull();

        dataSourceDao.deleteById(inputDatasourceId);
        dataSourceDao.deleteById(outputDatasourceId);
        projectDao.deleteById(projectDao.queryByCode(projectCode).getId());
    }
}
