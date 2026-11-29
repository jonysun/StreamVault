package com.flower.spirit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import com.flower.spirit.config.Global;
import com.flower.spirit.dao.VideoDataDao;
import com.flower.spirit.entity.VideoDataEntity;
import com.flower.spirit.utils.FileUtil;
import com.flower.spirit.utils.FileNameTemplateUtil;
import com.flower.spirit.utils.HttpUtil;

class AnalysisServiceDouyinCoverTest {
	private static final String COVER_URL = "https://example.com/cover.jpg";

	private AnalysisService service;
	private VideoDataDao videoDataDao;
	private String downloadType;
	private String fileNameTemplate;
	private boolean generateNfo;

	@BeforeEach
	void setUp() {
		downloadType = Global.downtype;
		fileNameTemplate = Global.filenametemplate;
		generateNfo = Global.getGeneratenfo;
		Global.downtype = "test";
		Global.filenametemplate = "";
		Global.getGeneratenfo = false;

		service = new AnalysisService();
		videoDataDao = mock(VideoDataDao.class);
		ReflectionTestUtils.setField(service, "videoDataDao", videoDataDao);
		ReflectionTestUtils.setField(service, "blockedWorkService", mock(BlockedWorkService.class));
		ReflectionTestUtils.setField(service, "rawPayloadService", mock(RawPayloadService.class));
		ReflectionTestUtils.setField(service, "authorProfileService", mock(AuthorProfileService.class));
	}

	@AfterEach
	void tearDown() {
		service.shutdownExecutors();
		Global.downtype = downloadType;
		Global.filenametemplate = fileNameTemplate;
		Global.getGeneratenfo = generateNfo;
	}

	@Test
	void storesLocalCoverPathWhenDownloadSucceeds() throws Exception {
		try (MockedStatic<HttpUtil> httpUtil = mockStatic(HttpUtil.class)) {
			httpUtil.when(() -> HttpUtil.downloadFileWithOkHttp(eq(COVER_URL), anyString(), anyString(), anyMap()))
					.thenReturn("0");

			service.putRecord("aweme-1", "title", "https://example.com/video.mp4", COVER_URL, "抖音",
					"https://www.douyin.com/video/aweme-1", "video", "", metadata());

			String filename = FileNameTemplateUtil.resolveFileName("title", "aweme-1", "creator", "0", "抖音");
			assertSavedCover(FileUtil.generateDir(false, Global.platform.douyin.name(), true, filename, null, "jpg"));
		}
	}

	@Test
	void storesRemoteCoverAndStillSavesRecordWhenDownloadFails() throws Exception {
		try (MockedStatic<HttpUtil> httpUtil = mockStatic(HttpUtil.class)) {
			httpUtil.when(() -> HttpUtil.downloadFileWithOkHttp(eq(COVER_URL), anyString(), anyString(), anyMap()))
					.thenReturn("1");

			service.putRecord("aweme-1", "title", "https://example.com/video.mp4", COVER_URL, "抖音",
					"https://www.douyin.com/video/aweme-1", "video", "", metadata());

			assertSavedCover(COVER_URL);
		}
	}

	@Test
	void storesRemoteCoverAndStillSavesRecordWhenDownloadThrows() throws Exception {
		try (MockedStatic<HttpUtil> httpUtil = mockStatic(HttpUtil.class)) {
			httpUtil.when(() -> HttpUtil.downloadFileWithOkHttp(eq(COVER_URL), anyString(), anyString(), anyMap()))
					.thenThrow(new IOException("network unavailable"));

			service.putRecord("aweme-1", "title", "https://example.com/video.mp4", COVER_URL, "抖音",
					"https://www.douyin.com/video/aweme-1", "video", "", metadata());

			assertSavedCover(COVER_URL);
		}
	}

	@Test
	void omitsEmptyOrInvalidCoverAndStillSavesRecord() throws Exception {
		try (MockedStatic<HttpUtil> httpUtil = mockStatic(HttpUtil.class)) {
			service.putRecord("aweme-1", "title", "https://example.com/video.mp4", "", "抖音",
					"https://www.douyin.com/video/aweme-1", "video", "", metadata());

			assertSavedCover(null);
			httpUtil.verifyNoInteractions();
		}
	}

	@Test
	void omitsNonHttpCoverAndStillSavesRecord() throws Exception {
		try (MockedStatic<HttpUtil> httpUtil = mockStatic(HttpUtil.class)) {
			service.putRecord("aweme-1", "title", "https://example.com/video.mp4", "file:///cover.jpg", "抖音",
					"https://www.douyin.com/video/aweme-1", "video", "", metadata());

			assertSavedCover(null);
			httpUtil.verifyNoInteractions();
		}
	}

	private void assertSavedCover(String expectedCover) {
		ArgumentCaptor<VideoDataEntity> captor = ArgumentCaptor.forClass(VideoDataEntity.class);
		verify(videoDataDao).save(captor.capture());
		assertThat(captor.getValue().getVideocover()).isEqualTo(expectedCover);
	}

	private Map<String, String> metadata() {
		Map<String, String> metadata = new HashMap<>();
		metadata.put("nickname", "creator");
		metadata.put("create_time", "0");
		metadata.put("jsonData", "{}");
		return metadata;
	}
}
