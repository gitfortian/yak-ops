package io.yak.ops.api.service;

import io.yak.ops.api.vo.DataSyncPreflightVO;
import io.yak.ops.dao.entity.User;

import com.fasterxml.jackson.databind.JsonNode;

public interface DataSyncPreflightService {

    /** Runs live target-table checks against the compiled pipeline parameters. */
    DataSyncPreflightVO check(User user, long projectCode, JsonNode parameters);
}
