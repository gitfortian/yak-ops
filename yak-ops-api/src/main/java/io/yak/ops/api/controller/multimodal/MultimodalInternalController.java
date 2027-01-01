package io.yak.ops.api.controller.multimodal;

import io.yak.ops.api.controller.BaseController;
import io.yak.ops.api.service.MultimodalWorkerService;
import io.yak.ops.api.utils.Result;
import io.yak.ops.multimodal.api.dto.WorkerClaimRequest;
import io.yak.ops.multimodal.api.dto.WorkerCompleteRequest;
import io.yak.ops.multimodal.api.dto.WorkerFailRequest;
import io.yak.ops.multimodal.api.dto.WorkerHeartbeatRequest;
import io.yak.ops.multimodal.api.vo.WorkerJobVO;

import java.io.IOException;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;

@Hidden
@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/multimodal")
public class MultimodalInternalController extends BaseController {

    private final MultimodalWorkerService workerService;

    @PostMapping("/jobs/claim")
    public Result<WorkerJobVO> claim(@RequestBody WorkerClaimRequest request) {
        return Result.success(workerService.claimJob(request == null ? null : request.getWorkerId()));
    }

    @PostMapping("/jobs/{jobId}/heartbeat")
    public Result<Boolean> heartbeat(@PathVariable("jobId") long jobId,
                                     @RequestBody WorkerHeartbeatRequest request) {
        workerService.heartbeat(jobId, request == null ? null : request.getWorkerId());
        return Result.success(true);
    }

    @PostMapping("/jobs/{jobId}/complete")
    public Result<Boolean> complete(@PathVariable("jobId") long jobId,
                                    @RequestBody WorkerCompleteRequest request) {
        workerService.complete(jobId, request == null ? null : request.getWorkerId(),
                request == null ? null : request.getResult());
        return Result.success(true);
    }

    @PostMapping("/jobs/{jobId}/fail")
    public Result<Boolean> fail(@PathVariable("jobId") long jobId,
                                @RequestBody WorkerFailRequest request) {
        workerService.fail(jobId, request == null ? null : request.getWorkerId(),
                request == null ? null : request.getError());
        return Result.success(true);
    }

    @GetMapping("/blobs")
    public void downloadBlob(@RequestParam("key") String key, HttpServletResponse response) {
        workerService.downloadBlob(key, response);
    }

    @PostMapping("/blobs")
    public Result<Map<String, Object>> uploadBlob(@RequestParam("key") String key,
                                                  HttpServletRequest request) {
        try {
            return Result.success(workerService.uploadBlob(key, request.getInputStream()));
        } catch (IOException exception) {
            throw new IllegalStateException("读取请求流失败", exception);
        }
    }
}
