package com.flower.spirit.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.flower.spirit.database.DatabaseWriteExecutor;
import com.flower.spirit.service.transaction.DirectDownloadQueueTransaction;

class DirectDownloadWorkerTest {

	@Test
	void classifiesKnownMediaTransportFailuresAndPreservesFallbackForUnknownErrors() throws Exception {
		assertFailureCode("upstream challenge", "UPSTREAM_CHALLENGE", new IOException("upstream challenge"));
		assertFailureCode("stream was reset: INTERNAL_ERROR", "HTTP2_STREAM_RESET",
				new IOException("stream was reset: INTERNAL_ERROR"));
		assertFailureCode("SSL peer shut down incorrectly", "TLS_CONNECTION_CLOSED",
				new IOException("SSL peer shut down incorrectly"));
		assertFailureCode("unrecognized failure", "RUNTIMEEXCEPTION", new IllegalStateException("unrecognized failure"));
	}

	private void assertFailureCode(String message, String expectedCode, Exception cause) throws Exception {
		DirectDownloadQueueTransaction transaction = mock(DirectDownloadQueueTransaction.class);
		DatabaseWriteExecutor writes = passThroughWrites();
		AnalysisService analysis = mock(AnalysisService.class);
		ProcessHistoryService history = mock(ProcessHistoryService.class);
		RuntimeControlService runtime = mock(RuntimeControlService.class);
		when(runtime.mayRun(TaskCategory.MEDIA_DOWNLOAD)).thenReturn(PauseDecision.permit());
		DirectDownloadClaim claim = new DirectDownloadClaim(1, "https://example.test/video", "douyin", null,
				"title", "author", DirectDownloadSource.SINGLE_LINK, null, 7, 1, 3, "lock-1");
		doThrow(new RuntimeException("download wrapper", cause)).when(analysis)
				.executeQueuedDownload(claim.sourceUrl(), claim.historyId());
		when(transaction.fail(eq(claim), eq(expectedCode), eq(message), any(Instant.class), any(Instant.class)))
				.thenReturn(true);
		DirectDownloadWorker worker = new DirectDownloadWorker(transaction, writes, analysis, history,
			runtime, mock(ApplicationReadinessGate.class), 1);

		try {
			ReflectionTestUtils.invokeMethod(worker, "process", claim);
			verify(transaction).fail(eq(claim), eq(expectedCode), eq(message), any(Instant.class), any(Instant.class));
		} finally {
			worker.shutdown();
		}
	}

	private DatabaseWriteExecutor passThroughWrites() {
		DatabaseWriteExecutor writes = mock(DatabaseWriteExecutor.class);
		when(writes.execute(anyString(), org.mockito.ArgumentMatchers.<Supplier<Object>>any()))
				.thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(1)).get());
		return writes;
	}
}
