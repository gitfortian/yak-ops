package io.yak.ops.multimodal.source;

import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.plugin.datasource.api.utils.PasswordUtils;

import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.amazonaws.auth.AWSStaticCredentialsProvider;
import com.amazonaws.auth.BasicAWSCredentials;
import com.amazonaws.client.builder.AwsClientBuilder;
import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.AmazonS3ClientBuilder;
import com.amazonaws.services.s3.model.ListObjectsV2Request;
import com.amazonaws.services.s3.model.ListObjectsV2Result;
import com.amazonaws.services.s3.model.S3Object;
import com.amazonaws.services.s3.model.S3ObjectSummary;

@Component
public class S3SourceConnector implements FileSourceConnector {

    @Override
    public String type() {
        return MultimodalConstants.SOURCE_S3;
    }

    @Override
    public void test(MultimodalSourcePO source) {
        AmazonS3 client = client(source);
        try {
            if (!client.doesBucketExistV2(source.getBucket())) {
                throw new IllegalStateException("S3 Bucket 不存在或无访问权限: " + source.getBucket());
            }
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("S3 连接测试失败: " + exception.getMessage(), exception);
        } finally {
            client.shutdown();
        }
    }

    @Override
    public SourceObjectPage listPage(MultimodalSourcePO source, String prefix, String continuationToken,
                                     int limit) {
        AmazonS3 client = client(source);
        try {
            int pageSize = Math.max(1, Math.min(1000, limit));
            String token = StringUtils.trimToNull(continuationToken);
            while (true) {
                ListObjectsV2Request request = new ListObjectsV2Request()
                        .withBucketName(source.getBucket())
                        .withPrefix(StringUtils.defaultString(prefix))
                        .withMaxKeys(pageSize);
                if (token != null) {
                    request.withContinuationToken(token);
                }
                ListObjectsV2Result listing = client.listObjectsV2(request);
                List<RemoteObject> objects = new ArrayList<>();
                for (S3ObjectSummary summary : listing.getObjectSummaries()) {
                    if (summary.getKey() != null && summary.getKey().endsWith("/")) {
                        continue;
                    }
                    RemoteObject object = new RemoteObject();
                    object.setKey(summary.getKey());
                    object.setSize(summary.getSize());
                    object.setEtag(summary.getETag());
                    object.setLastModified(summary.getLastModified());
                    objects.add(object);
                }
                token = listing.isTruncated() ? StringUtils.trimToNull(listing.getNextContinuationToken()) : null;
                if (!objects.isEmpty() || token == null) {
                    SourceObjectPage page = new SourceObjectPage();
                    page.setObjects(objects);
                    page.setNextToken(token);
                    return page;
                }
            }
        } catch (Exception exception) {
            throw new IllegalStateException("S3 列举对象失败: " + exception.getMessage(), exception);
        } finally {
            client.shutdown();
        }
    }

    @Override
    public void download(MultimodalSourcePO source, String key, File target) {
        AmazonS3 client = client(source);
        try (S3Object object = client.getObject(source.getBucket(), key)) {
            Files.copy(object.getObjectContent(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception exception) {
            throw new IllegalStateException("S3 下载对象失败: " + exception.getMessage(), exception);
        } finally {
            client.shutdown();
        }
    }

    private AmazonS3 client(MultimodalSourcePO source) {
        BasicAWSCredentials credentials = new BasicAWSCredentials(
                source.getAccessKey(), PasswordUtils.decodePassword(source.getSecretKey()));
        String region = StringUtils.defaultIfBlank(source.getRegion(), "us-east-1");
        AwsClientBuilder.EndpointConfiguration endpoint = StringUtils.isBlank(source.getEndpoint())
                ? null
                : new AwsClientBuilder.EndpointConfiguration(source.getEndpoint(), region);
        AmazonS3ClientBuilder builder = AmazonS3ClientBuilder.standard()
                .withCredentials(new AWSStaticCredentialsProvider(credentials))
                .withPathStyleAccessEnabled(true);
        if (endpoint != null) {
            builder.withEndpointConfiguration(endpoint);
        } else {
            builder.withRegion(region);
        }
        return builder.build();
    }
}
