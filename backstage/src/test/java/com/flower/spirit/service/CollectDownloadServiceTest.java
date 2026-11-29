package com.flower.spirit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.TransientDataAccessResourceException;

import com.flower.spirit.entity.VideoDataEntity;
import com.flower.spirit.database.DatabaseWriteExecutor;
import com.flower.spirit.platform.DownloadResult;
import com.flower.spirit.platform.DouyinGlobalCooldownException;
import com.flower.spirit.platform.DouyinWorkFetchException;
import com.flower.spirit.platform.PlatformCatalog;
import com.flower.spirit.platform.WorkContentType;
import com.flower.spirit.platform.WorkMetadata;
import com.flower.spirit.platform.WorkMetadataValidationException;
import com.flower.spirit.service.WorkIngestService.IngestResult;
import com.flower.spirit.service.WorkPersistenceService.PersistenceResult;
import com.flower.spirit.service.transaction.CollectDownloadTransaction;

@ExtendWith(MockitoExtension.class)
class CollectDownloadServiceTest {

	private static final Instant NOW = Instant.parse("2026-07-27T08:00:00Z");

	@Mock private WorkIngestService ingestService;
	@Mock private CollectDownloadTransaction transaction;
	@Mock private DatabaseWriteExecutor databaseWriteExecutor;
	@Mock private CollectEnqueueService collectEnqueueService;

	private CollectDownloadService service;
	private CollectDownloadClaim claim;

	@BeforeEach
	void setUp() {
		org.mockito.Mockito.lenient().when(databaseWriteExecutor.execute(anyString(),
				org.mockito.ArgumentMatchers.<Supplier<Object>>any()))
				.thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(1)).get());
		service = new CollectDownloadService(ingestService, transaction, databaseWriteExecutor, collectEnqueueService);
		claim = claim("work-a");
	}

	@Test
	void legacyClaimWithoutSnapshotWaitsForDeduplicatedListRefreshWithoutCallingF2() {
		CollectDownloadClaim legacy = new CollectDownloadClaim(9, 12, 7, "收藏作者", "douyin", "legacy-work",
				"video", "NEW", 3, 2, 4, "worker:legacy");
		when(transaction.deferForSnapshotRefresh(eq(legacy), eq(NOW.plusSeconds(900)), eq(NOW))).thenReturn(6);
		when(collectEnqueueService.enqueueSnapshotRefresh(7))
				.thenReturn(new CollectEnqueueResult(90, 91L, CollectRunState.QUEUED, true, false));

		service.process(legacy, NOW);

		verify(transaction).deferForSnapshotRefresh(legacy, NOW.plusSeconds(900), NOW);
		verify(collectEnqueueService).enqueueSnapshotRefresh(7);
		verify(ingestService, never()).ingest(anyString(), anyDirectory(), eq(false), isNull());
		verify(ingestService, never()).ingest(anyString(), anyDirectory(), eq(false), isNull(), anyString());
	}

	@Test
	void completedWorkUsesCanonicalSourceAndCompletesOnlyItsClaim() {
		IngestResult result = completed(true);
		when(ingestService.ingest(eq("https://www.douyin.com/video/work-a"), anyDirectory(), eq(false), isNull(),
				eq(claim.metadataSnapshot())))
				.thenReturn(result);

		service.process(claim, NOW);

		verify(transaction).complete(claim, result, NOW);
		verify(transaction, never()).retryOrFail(any(), anyString(), anyString(), anyString(), any());
		verify(transaction, never()).fail(any(), anyString(), anyString(), anyString(), any());
	}

	@Test
	void eachWorkGetsAStableSeparateOutputDirectory() {
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenReturn(completed(true));
		ArgumentCaptor<Function<WorkMetadata, Path>> directory = directoryCaptor();

		service.process(claim, NOW);

		verify(ingestService).ingest(anyString(), directory.capture(), eq(false), isNull(),
				eq(claim.metadataSnapshot()));
		String normalized = directory.getValue().apply(metadata()).toString().replace('\\', '/');
		assertThat(normalized).contains("work-a");
	}

	@Test
	void queuedIngestIsRetriedInsteadOfBeingMarkedSuccessful() {
		IngestResult queued = new IngestResult(DownloadResult.Status.QUEUED, null, metadata(), null,
				"aria2 accepted", Path.of("staging"));
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenReturn(queued);

		service.process(claim, NOW);

		verify(transaction).retryOrFail(eq(claim), eq("INGEST_NOT_TERMINAL"),
				org.mockito.ArgumentMatchers.contains("aria2 accepted"), anyString(), eq(NOW));
		verify(transaction, never()).complete(any(), any(), any());
	}

	@Test
	void oneNetworkFailureSchedulesOnlyThatItemForRetry() {
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new WorkMetadataValidationException(
						"Douyin download failed", new IOException("unexpected end of stream")));

		service.process(claim, NOW);

		verify(transaction).retryOrFail(eq(claim), eq("NETWORK_IO"),
				org.mockito.ArgumentMatchers.contains("unexpected end of stream"), anyString(), eq(NOW));
		verify(transaction, never()).fail(any(), anyString(), anyString(), anyString(), any());
	}

	@Test
	void classifiesKnownMediaTransportFailuresSeparately() {
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new WorkMetadataValidationException("Douyin download failed",
						new IOException("stream was reset: INTERNAL_ERROR")));

		service.process(claim, NOW);

		verify(transaction).retryOrFail(eq(claim), eq("HTTP2_STREAM_RESET"),
				org.mockito.ArgumentMatchers.contains("stream was reset: INTERNAL_ERROR"), anyString(), eq(NOW));
	}
	@Test
	void claimedListSnapshotIsPassedIntoWorkIngest() {
		String snapshot = "{\"aweme_detail\":{\"aweme_id\":\"work-a\"}}";
		CollectDownloadClaim snapshotClaim = new CollectDownloadClaim(1, 10, 7, "task", "douyin", "work-a",
				"video", "NEW", 1, 1, 4, "worker:lease", snapshot);
		IngestResult result = completed(true);
		when(ingestService.ingest(eq("https://www.douyin.com/video/work-a"), anyDirectory(), eq(false),
				isNull(), eq(snapshot))).thenReturn(result);

		service.process(snapshotClaim, NOW);

		verify(ingestService).ingest(eq("https://www.douyin.com/video/work-a"), anyDirectory(), eq(false),
				isNull(), eq(snapshot));
		verify(transaction).complete(snapshotClaim, result, NOW);
	}

	@Test
	void cooldownDuringIngestDefersWithoutConsumingRetryBudget() {
		Instant retryAt = Instant.parse("2026-08-03T01:00:05Z");
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new DouyinGlobalCooldownException("Douyin global cooldown is active", retryAt));

		service.process(claim, NOW);

		verify(transaction).deferForCooldown(claim, retryAt, "Douyin global cooldown is active", NOW);
		verify(transaction, never()).retryOrFail(any(), anyString(), anyString(), anyString(), any());
		verify(transaction, never()).fail(any(), anyString(), anyString(), anyString(), any());
	}

	@Test
	void dtkNodeCooldownInsideAdapterWrapperDefersWithoutConsumingRetryBudget() {
		var nodeCooldown = new CollectFetchException("DTK_NODE_COOLDOWN", "DTK 节点仍在冷却", 44L);
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new WorkMetadataValidationException("Douyin DTK parsing failed", nodeCooldown));

		service.process(claim, NOW);

		verify(transaction).deferForCooldown(eq(claim), eq(NOW.plusSeconds(44)),
				eq("DTK 节点仍在冷却"), eq(NOW));
		verify(transaction, never()).retryOrFail(any(), anyString(), anyString(), anyString(), any());
		verify(transaction, never()).fail(any(), anyString(), anyString(), anyString(), any());
	}

	@Test
	void dtkNotFoundIsRecordedAsPermanentUnavailableWork() {
		var notFound = new CollectFetchException("DTK_WORK_NOT_FOUND", "DTK 作品详情不存在 status=404");
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new WorkMetadataValidationException("Douyin DTK parsing failed", notFound));

		service.process(claim, NOW);

		verify(transaction).fail(eq(claim), eq("DTK_WORK_NOT_FOUND"),
				org.mockito.ArgumentMatchers.contains("作品详情不存在"), anyString(), eq(NOW));
		verify(transaction, never()).retryOrFail(any(), anyString(), anyString(), anyString(), any());
	}

	@Test
	void existingDownloadTargetGetsOneRetryThenAllowsAtomicReplacement() {
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new WorkMetadataValidationException("download target already exists: /app/resources/work-a"));
		service.process(claim, NOW);
		verify(transaction).retryOrFail(eq(claim), eq("DOWNLOAD_TARGET_EXISTS"), anyString(), anyString(), eq(NOW));

		CollectDownloadClaim retry = new CollectDownloadClaim(claim.id(), claim.runId(), claim.taskId(),
				claim.taskName(), claim.platformKey(), claim.workId(), claim.mediaType(), "RETRY", claim.ordinal(),
				2, claim.maxAttempts(), claim.lockToken(), claim.metadataSnapshot());
		IngestResult result = completed(true);
		when(ingestService.ingest(anyString(), anyDirectory(), eq(true), isNull(), eq(retry.metadataSnapshot())))
				.thenReturn(result);
		service.process(retry, NOW);
		verify(ingestService).ingest(eq("https://www.douyin.com/video/work-a"), anyDirectory(), eq(true), isNull(),
				eq(retry.metadataSnapshot()));
		verify(transaction).complete(retry, result, NOW);
	}

	@Test
	void upstreamFailureThatOpenedCooldownStillConsumesOnlyItsOwnRetryAttempt() {
		Instant retryAt = Instant.parse("2026-08-03T01:00:05Z");
		var f2 = new DouyinWorkFetchException("F2_UPSTREAM_SOFT_BLOCK", "empty detail response",
				"REMOTE_API", true, false, 200, "APIRetryExhaustedError");
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new DouyinGlobalCooldownException("empty detail response", retryAt, true, f2));

		service.process(claim, NOW);

		verify(transaction).retryOrFail(eq(claim), eq("F2_UPSTREAM_SOFT_BLOCK"),
				org.mockito.ArgumentMatchers.contains("empty detail response"), anyString(), eq(NOW));
		verify(transaction, never()).deferForCooldown(any(), any(), anyString(), any());
	}

	@Test
	void unavailableRemoteWorkStopsAutomaticRetryWithoutChangingOtherItems() {
		var cause = new DouyinWorkFetchException("F2_WORK_UNAVAILABLE", "Douyin work is no longer available",
				"REMOTE_API", false, false, 404, "HTTPStatusError");
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new WorkMetadataValidationException("Douyin parsing failed", cause));

		service.process(claim, NOW);

		verify(transaction).fail(eq(claim), eq("F2_WORK_UNAVAILABLE"),
				org.mockito.ArgumentMatchers.contains("no longer available"), anyString(), eq(NOW));
		verify(transaction, never()).retryOrFail(any(), anyString(), anyString(), anyString(), any());
	}

	@Test
	void temporaryRemoteResponseUsesTypedRetryCodeInsteadOfNetworkIo() {
		var cause = new DouyinWorkFetchException("F2_UPSTREAM_RESPONSE_ERROR", "Douyin response was invalid",
				"REMOTE_API", true, false, null, "APIResponseError");
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new WorkMetadataValidationException("Douyin parsing failed", cause));

		service.process(claim, NOW);

		verify(transaction).retryOrFail(eq(claim), eq("F2_UPSTREAM_RESPONSE_ERROR"),
				org.mockito.ArgumentMatchers.contains("response was invalid"), anyString(), eq(NOW));
	}

	@Test
	void permanentSchemaValidationFailsOnlyTheClaimedItem() {
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new WorkMetadataValidationException("formal platform work ID is required"));

		service.process(claim, NOW);

		verify(transaction).fail(eq(claim), eq("WORK_VALIDATION_FAILED"),
				org.mockito.ArgumentMatchers.contains("work ID is required"), anyString(), eq(NOW));
		verify(transaction, never()).retryOrFail(any(), anyString(), anyString(), anyString(), any());
	}

	@Test
	void blockedWorkIsSkippedWithoutConsumingRetryBudget() {
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenThrow(new WorkMetadataValidationException("work is blocked: douyin/work-a"));

		service.process(claim, NOW);

		verify(transaction).skipBlocked(eq(claim), org.mockito.ArgumentMatchers.contains("blocked"), eq(NOW));
		verify(transaction, never()).retryOrFail(any(), anyString(), anyString(), anyString(), any());
		verify(transaction, never()).fail(any(), anyString(), anyString(), anyString(), any());
	}

	@Test
	void unsupportedPlatformFailsBeforeIngest() {
		CollectDownloadClaim unsupported = new CollectDownloadClaim(2, 10, 7, "task", "bilibili", "work-b",
				"video", "NEW", 1, 1, 4, "worker:lease");

		service.process(unsupported, NOW);

		verify(ingestService, never()).ingest(anyString(), anyDirectory(), eq(false), isNull());
		verify(transaction).fail(eq(unsupported), eq("UNSUPPORTED_PLATFORM"), anyString(), anyString(), eq(NOW));
	}

	@Test
	void databaseCompletionFailureRetriesTheClaimWithDatabaseCode() {
		IngestResult result = completed(true);
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenReturn(result);
		org.mockito.Mockito.doThrow(new TransientDataAccessResourceException("database is locked"))
				.when(transaction).complete(claim, result, NOW);

		service.process(claim, NOW);

		verify(transaction).retryOrFail(eq(claim), eq("SQLITE_BUSY"),
				org.mockito.ArgumentMatchers.contains("database is locked"), anyString(), eq(NOW));
	}

	@Test
	void nullClaimIsRejectedBeforeAnyTransactionCall() {
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.process(null, NOW))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("claim");
		verify(transaction, never()).fail(any(), anyString(), anyString(), anyString(), any());
	}

	@Test
	void auditRepairForcesExistingWorkThroughReplacementIngest() {
		CollectDownloadClaim audit = new CollectDownloadClaim(3, 10, 7, "收藏作者", "douyin", "work-a",
				"video", "AUDIT_REPAIR", 1, 1, 4, "worker:audit", claim.metadataSnapshot());
		IngestResult result = completed(false);
		when(ingestService.ingest(anyString(), anyDirectory(), eq(true), isNull(), eq(claim.metadataSnapshot())))
				.thenReturn(result);

		service.process(audit, NOW);

		verify(ingestService).ingest(eq("https://www.douyin.com/video/work-a"), anyDirectory(), eq(true), isNull(),
				eq(claim.metadataSnapshot()));
		verify(transaction).complete(audit, result, NOW);
	}

	@Test
	void manuallyRetriedAuditStillForcesReplacementIngest() {
		CollectDownloadClaim audit = new CollectDownloadClaim(3, 10, 7, "收藏作者", "douyin", "work-a",
				"video", "MANUAL_RETRY_AUDIT_REPAIR", 1, 1, 4, "worker:audit", claim.metadataSnapshot());
		IngestResult result = completed(false);
		when(ingestService.ingest(anyString(), anyDirectory(), eq(true), isNull(), eq(claim.metadataSnapshot())))
				.thenReturn(result);

		service.process(audit, NOW);

		verify(transaction).complete(audit, result, NOW);
	}

	@Test
	void staleCompletionDoesNotConsumeAnotherDownloadAttempt() {
		IngestResult result = completed(true);
		when(ingestService.ingest(anyString(), anyDirectory(), eq(false), isNull(), eq(claim.metadataSnapshot())))
				.thenReturn(result);
		org.mockito.Mockito.doThrow(new IllegalStateException(
				"Collection download item 1 was not RUNNING during transition to COMPLETED"))
				.when(transaction).complete(claim, result, NOW);

		service.process(claim, NOW);

		verify(transaction, never()).retryOrFail(any(), anyString(), anyString(), anyString(), any());
		verify(transaction, never()).fail(any(), anyString(), anyString(), anyString(), any());
	}

	private CollectDownloadClaim claim(String workId) {
		return new CollectDownloadClaim(1, 10, 7, "收藏作者", "douyin", workId, "video", "NEW", 1, 1, 4,
				"worker:lease", "{\"aweme_detail\":{\"aweme_id\":\"" + workId + "\"}}");
	}

	private IngestResult completed(boolean created) {
		VideoDataEntity video = new VideoDataEntity();
		video.setId(30);
		return new IngestResult(DownloadResult.Status.COMPLETED, null, metadata(),
				PersistenceResult.video(created, video), created ? null : "work already exists", null);
	}

	private WorkMetadata metadata() {
		return WorkMetadata.builder().platform(PlatformCatalog.requireByKey("douyin"))
				.workId("work-a").contentType(WorkContentType.VIDEO).title("作品 A")
				.sourceUrl("https://www.douyin.com/video/work-a").mediaResources(List.of()).build();
	}

	@SuppressWarnings("unchecked")
	private Function<WorkMetadata, Path> anyDirectory() {
		return any(Function.class);
	}

	@SuppressWarnings("unchecked")
	private ArgumentCaptor<Function<WorkMetadata, Path>> directoryCaptor() {
		return ArgumentCaptor.forClass(Function.class);
	}
}
