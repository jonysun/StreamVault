package com.flower.spirit.platform.adapter;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.flower.spirit.config.Global;
import com.flower.spirit.platform.DownloadResult;
import com.flower.spirit.platform.DouyinGlobalCooldownException;
import com.flower.spirit.platform.DouyinWorkFetchException;
import com.flower.spirit.platform.PlatformCatalog;
import com.flower.spirit.platform.PlatformResolver;
import com.flower.spirit.platform.WorkContentType;
import com.flower.spirit.platform.WorkDownloadRequest;
import com.flower.spirit.platform.WorkMediaResource;
import com.flower.spirit.platform.WorkMetadata;
import com.flower.spirit.platform.WorkMetadataValidationException;
import com.flower.spirit.platform.WorkParseRequest;
import com.flower.spirit.service.PlatformCookieService;
import com.flower.spirit.service.DouyinF2RequestCoordinator;
import com.flower.spirit.service.DouyinDataProviderService;
import com.flower.spirit.utils.AuthorIdentityUtil;
import com.flower.spirit.utils.DouUtil;
import com.flower.spirit.utils.EmbyMetadataGenerator;
import com.flower.spirit.utils.DouyinSourceUrlUtil;

@Component
public class DouyinPlatformAdapter implements PlatformWorkAdapter {
	private static final Logger logger = LoggerFactory.getLogger(DouyinPlatformAdapter.class);

	private final PlatformResolver resolver;
	private final PlatformCookieService cookieService;
	private final Gateway gateway;
	private final DouyinF2RequestCoordinator requestCoordinator;
	private final DouyinDataProviderService dataProviderService;
	private final ThreadLocal<String> operationCookie = new ThreadLocal<>();

	public DouyinPlatformAdapter(PlatformResolver resolver, PlatformCookieService cookieService,
			DouyinF2RequestCoordinator requestCoordinator) {
		this(resolver, cookieService, systemGateway(), requestCoordinator, null);
	}

	DouyinPlatformAdapter(PlatformResolver resolver, PlatformCookieService cookieService, Gateway gateway) {
		this(resolver, cookieService, gateway, new DouyinF2RequestCoordinator(), null);
	}

	DouyinPlatformAdapter(PlatformResolver resolver, PlatformCookieService cookieService, Gateway gateway,
			DouyinF2RequestCoordinator requestCoordinator) {
		this(resolver, cookieService, gateway, requestCoordinator, null);
	}

	@Autowired
	public DouyinPlatformAdapter(PlatformResolver resolver, PlatformCookieService cookieService,
			DouyinF2RequestCoordinator requestCoordinator, DouyinDataProviderService dataProviderService) {
		this(resolver, cookieService, systemGateway(), requestCoordinator, dataProviderService);
	}

	DouyinPlatformAdapter(PlatformResolver resolver, PlatformCookieService cookieService, Gateway gateway,
			DouyinF2RequestCoordinator requestCoordinator, DouyinDataProviderService dataProviderService) {
		this.resolver = java.util.Objects.requireNonNull(resolver, "resolver");
		this.cookieService = java.util.Objects.requireNonNull(cookieService, "cookieService");
		this.gateway = java.util.Objects.requireNonNull(gateway, "gateway");
		this.requestCoordinator = java.util.Objects.requireNonNull(requestCoordinator, "requestCoordinator");
		this.dataProviderService = dataProviderService;
	}

	@Override
	public String platformKey() {
		return "douyin";
	}

	@Override
	public boolean supports(String input) {
		return resolver.resolve(input)
				.map(value -> "douyin".equals(value.platform().getKey()))
				.orElse(false);
	}

	@Override
	public OperationScope openOperationScope(String purpose) {
		if (dataProviderService != null && dataProviderService.isDtkOnly()) return OperationScope.NOOP;
		String previous = operationCookie.get();
		if (previous != null && !previous.isBlank()) return OperationScope.NOOP;
		String cookie = requireCookie(purpose == null || purpose.isBlank() ? "work_operation" : purpose);
		operationCookie.set(cookie);
		return operationCookie::remove;
	}

	@Override
	public WorkMetadata parse(WorkParseRequest request) {
		String requestWorkId = DouUtil.extractWorkId(request.getUrl());
		if (request.getRawMetadata() != null && !request.getRawMetadata().isBlank()
				&& requestWorkId != null && !requestWorkId.isBlank()) {
			try {
				return parseSnapshot(request.getRawMetadata(), requestWorkId, request.getInput(), request.getUrl());
			} catch (RuntimeException error) {
				logger.warn("[DouyinSnapshot] rejected list snapshot workId={} reason={}; falling back to detail request",
						requestWorkId, error.getMessage());
			}
		}
		if (dataProviderService != null && (dataProviderService.isDtkOnly() || dataProviderService.isAuto())) {
			String inputWorkId = DouUtil.extractWorkId(request.getUrl());
			if (inputWorkId == null || inputWorkId.isBlank()) {
				throw new WorkMetadataValidationException("Douyin input does not contain a video or note work ID");
			}
			try {
				if (dataProviderService.isDtkOnly()) {
					return parseRaw(dataProviderService.current().fetchWorkData(inputWorkId), inputWorkId,
							request.getInput(), request.getUrl());
				}
				if (!cookieService.hasConfiguredDouyinCookie()) {
					return parseRaw(dataProviderService.fetchDtkWorkData(inputWorkId), inputWorkId,
							request.getInput(), request.getUrl());
				}
				String cookie = requireCookie("single_work_parse");
				try {
					String resolvedUrl = gateway.resolve(request.getUrl());
					String resolvedWorkId = DouUtil.extractWorkId(resolvedUrl);
					String raw = gateway.fetch(resolvedWorkId == null ? inputWorkId : resolvedWorkId, cookie);
					return parseRaw(raw, inputWorkId, request.getInput(), resolvedUrl);
				} catch (Exception f2Error) {
					if (f2Error instanceof RuntimeException runtimeError
							&& !dataProviderService.shouldFailover(runtimeError)) throw runtimeError;
					logger.warn("[DouyinProvider] failover operation=WORK_DETAIL from=F2 to=DTK reason={}",
							f2Error.getMessage());
					return parseRaw(dataProviderService.fetchDtkWorkData(inputWorkId), inputWorkId,
							request.getInput(), request.getUrl());
				}
			} catch (RuntimeException error) {
				throw new WorkMetadataValidationException("Douyin DTK parsing failed", error);
			}
		}
		String cookie = requireCookie("single_work_parse");
		try (DouyinF2RequestCoordinator.Permit ignored = requestCoordinator.acquire()) {
			if (cookieService.isDouyinGlobalRiskCooldownActive()) {
				throw new DouyinGlobalCooldownException("Douyin global cooldown is active",
						cookieService.douyinGlobalRiskCooldownRetryAt(Duration.ofSeconds(5)));
			}
			if (cookieService.isDouyinDetailSoftBackoffActive()) {
				throw new DouyinGlobalCooldownException("Douyin detail endpoint soft backoff is active",
						cookieService.douyinDetailSoftBackoffRetryAt(Duration.ofSeconds(5)));
			}
			String resolvedUrl = gateway.resolve(request.getUrl());
			String inputWorkId = DouUtil.extractWorkId(resolvedUrl);
			if (inputWorkId == null || inputWorkId.isBlank()) {
				throw new WorkMetadataValidationException("Douyin input does not contain a video or note work ID");
			}
			String raw;
			try {
				raw = gateway.fetch(inputWorkId, cookie);
			} catch (DouyinWorkFetchException e) {
				if ("F2_UPSTREAM_SOFT_BLOCK".equals(e.errorCode())) {
					cookieService.reportDetailSoftBlock("douyin", e.errorCode());
					throw new DouyinGlobalCooldownException(e.getMessage(),
							cookieService.douyinDetailSoftBackoffRetryAt(Duration.ofSeconds(5)), true, e);
				}
				if (e.cooldownApplied()) {
					cookieService.reportRisk("\u6296\u97f3", cookie, e.errorCode());
					throw new DouyinGlobalCooldownException(riskFailureMessage(e.getMessage(), "parsing"),
							cookieService.douyinGlobalRiskCooldownRetryAt(Duration.ofSeconds(5)), true, e);
				}
				throw new WorkMetadataValidationException("Douyin parsing failed: " + e.errorCode(), e);
			}
			WorkMetadata metadata = parseRaw(raw, inputWorkId, request.getInput(), resolvedUrl);
			cookieService.reportSuccess("抖音", cookie);
			return metadata;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new WorkMetadataValidationException("Douyin F2 request coordination was interrupted", e);
		} catch (IOException e) {
			if (reportRisk(cookie, e.getMessage())) {
				throw new DouyinGlobalCooldownException(riskFailureMessage(e.getMessage(), "parsing"),
						cookieService.douyinGlobalRiskCooldownRetryAt(Duration.ofSeconds(5)));
			}
			throw new WorkMetadataValidationException("Douyin parsing failed", e);
		} catch (WorkMetadataValidationException e) {
			if (!(e instanceof DouyinGlobalCooldownException)) {
				reportRisk(cookie, e.getMessage());
			}
			throw e;
		}
	}

	private WorkMetadata parseSnapshot(String raw, String expectedWorkId, String originalInput, String resolvedUrl) {
		JSONObject root = parseObject(raw);
		JSONObject detail = DouUtil.findAwemeDetail(root);
		String snapshotWorkId = detail == null ? null : detail.getString("aweme_id");
		if (snapshotWorkId == null || snapshotWorkId.isBlank()) {
			throw new WorkMetadataValidationException("Douyin list snapshot has no work ID");
		}
		if (!expectedWorkId.equals(snapshotWorkId.trim())) {
			throw new WorkMetadataValidationException("Douyin list snapshot work ID does not match request");
		}
		WorkMetadata metadata = parseRaw(raw, expectedWorkId, originalInput, resolvedUrl);
		if (!expectedWorkId.equals(metadata.getWorkId())) {
			throw new WorkMetadataValidationException("Douyin list snapshot parsed a different work ID");
		}
		logger.info("[DouyinSnapshot] accepted list snapshot workId={} contentType={} resources={}", expectedWorkId,
				metadata.getContentType(), metadata.getMediaResources().size());
		return metadata;
	}

	@Override
	public DownloadResult download(WorkMetadata metadata, WorkDownloadRequest request) {
		if (metadata == null || request == null) {
			throw new IllegalArgumentException("metadata and download request are required");
		}
		if (!"douyin".equals(metadata.getPlatformKey())) {
			throw new WorkMetadataValidationException("Douyin adapter cannot download another platform work");
		}
		boolean dtkMode = dataProviderService != null && dataProviderService.isDtkOnly();
		boolean autoMode = dataProviderService != null && dataProviderService.isAuto();
		boolean useDtk = dtkMode || (autoMode && !cookieService.hasConfiguredDouyinCookie());
		String cookie = useDtk ? "" : requireCookie("single_work_download");
		try {
			List<WorkMediaResource> downloaded;
			try {
				downloaded = downloadResources(metadata, request, cookie);
			} catch (IOException firstError) {
				if (autoMode && !useDtk && dataProviderService.shouldFailover(firstError)) {
					logger.warn("[DouyinProvider] failover operation=MEDIA_DOWNLOAD from=F2 to=DTK workId={} reason={}",
							metadata.getWorkId(), firstError.getMessage());
					String refreshedRaw = dataProviderService.fetchDtkWorkData(metadata.getWorkId());
					WorkMetadata refreshed = parseRaw(refreshedRaw, metadata.getWorkId(), metadata.getOriginalAddress(),
							metadata.getSourceUrl());
					cookie = "";
					downloaded = downloadResources(refreshed, request, cookie);
				} else {
					if (!isStaleMediaError(firstError)) throw firstError;
					if (useDtk && !com.flower.spirit.config.Global.dtkDetailRefreshEnabled) throw firstError;
					logger.warn("[DouyinMedia] stale or rejected media URL workId={} sourceUrl={}; refreshing detail once reason={}",
							metadata.getWorkId(), safeUrl(metadata.getSourceUrl()), firstError.getMessage());
					String refreshedRaw;
					if (useDtk) {
						refreshedRaw = dataProviderService.current().fetchWorkData(metadata.getWorkId());
					} else {
						try {
							refreshedRaw = gateway.fetch(metadata.getWorkId(), cookie);
						} catch (IOException f2Error) {
							if (!autoMode) throw f2Error;
							logger.warn("[DouyinProvider] failover operation=MEDIA_REFRESH from=F2 to=DTK reason={}",
									f2Error.getMessage());
							refreshedRaw = dataProviderService.fetchDtkWorkData(metadata.getWorkId());
						} catch (RuntimeException f2Error) {
							if (!autoMode || !dataProviderService.shouldFailover(f2Error)) throw f2Error;
							logger.warn("[DouyinProvider] failover operation=MEDIA_REFRESH from=F2 to=DTK reason={}",
									f2Error.getMessage());
							refreshedRaw = dataProviderService.fetchDtkWorkData(metadata.getWorkId());
						}
					}
					WorkMetadata refreshed = parseRaw(refreshedRaw, metadata.getWorkId(), metadata.getOriginalAddress(),
							metadata.getSourceUrl());
					logger.info("[DouyinMedia] detail refreshed after 404 workId={} resources={}", metadata.getWorkId(),
							refreshed.getMediaResources().size());
					downloaded = downloadResources(refreshed, request, cookie);
				}
			}
			if (downloaded.isEmpty()) {
				throw new WorkMetadataValidationException("Douyin work has no downloadable visual media");
			}
			cookieService.reportSuccess("抖音", cookie);
			return DownloadResult.completed(downloaded);
		} catch (IOException e) {
			if (cookie != null && !cookie.isBlank() && reportRisk(cookie, e.getMessage())) {
				throw new DouyinGlobalCooldownException(riskFailureMessage(e.getMessage(), "download"),
						cookieService.douyinGlobalRiskCooldownRetryAt(Duration.ofSeconds(5)));
			}
			throw new WorkMetadataValidationException("Douyin download failed", e);
		}
	}

	private List<WorkMediaResource> downloadResources(WorkMetadata metadata, WorkDownloadRequest request,
			String cookie) throws IOException {
		List<WorkMediaResource> downloaded = new ArrayList<>();
		Set<String> downloadedSourceKeys = new LinkedHashSet<>();
		for (WorkMediaResource source : metadata.getMediaResources()) {
			String sourceUrl = source.getSourceUrl();
			String sourceKey = source.getType() + "\u0000" + (sourceUrl == null ? "" : sourceUrl.trim());
			if (!sourceUrlIsBlank(sourceUrl) && !downloadedSourceKeys.add(sourceKey)) {
				logger.info("[DouyinMedia] skip duplicate resource workId={} order={} type={}", metadata.getWorkId(),
						source.getOrder(), source.getType());
				continue;
			}
			String extension = extension(source);
			String filename = source.getType() == WorkMediaResource.Type.AUDIO
					? safeName(metadata.getWorkId()) + "-audio." + extension
					: safeName(metadata.getWorkId()) + "-index-" + source.getOrder() + "." + extension;
			Path target = request.getOutputDirectory().resolve(filename);
			logResourceDiagnostic(metadata, source);
			Path local;
			try {
				local = gateway.download(source, target, cookie);
			} catch (IOException error) {
				if (source.getType() == WorkMediaResource.Type.AUDIO) {
					// Background music is auxiliary: the visual media is already downloaded, so a
					// failed audio track must not fail the whole work.
					logger.warn("[DouyinMedia] skip optional audio resource workId={} order={} reason={}",
							metadata.getWorkId(), source.getOrder(), error.getMessage());
					continue;
				}
				throw error;
			}
			downloaded.add(new WorkMediaResource(source.getOrder(), source.getType(), source.getSourceUrl(),
				local, extension, source.getRequestHeaders()));
		}
		if (metadata.getContentType() == WorkContentType.VIDEO) {
			String coverUrl = metadata.getCoverUrl();
			if (sourceUrlIsBlank(coverUrl)) {
				WorkMediaResource refreshedCover = retryCoverFromFreshDetail(metadata, request, cookie,
						downloaded.size(), null);
				if (refreshedCover != null) downloaded.add(refreshedCover);
			} else {
				try {
					WorkMediaResource cover = downloadCover(metadata, coverUrl, request, cookie, downloaded.size());
					downloaded.add(cover);
				} catch (IOException error) {
					if (isStaleMediaError(error)) {
						WorkMediaResource refreshedCover = retryCoverFromFreshDetail(metadata, request, cookie,
								downloaded.size(), error);
						if (refreshedCover != null) downloaded.add(refreshedCover);
					} else if (reportRisk(cookie, error.getMessage())) {
						throw new DouyinGlobalCooldownException(
								riskFailureMessage(error.getMessage(), "cover download"),
								cookieService.douyinGlobalRiskCooldownRetryAt(Duration.ofSeconds(5)));
					} else {
						logger.warn("[DouyinMedia] cover download failed workId={} category=non-stale",
								metadata.getWorkId());
					}
				}
			}
		}
		return downloaded;
	}

	private WorkMediaResource downloadCover(WorkMetadata metadata, String coverUrl, WorkDownloadRequest request,
			String cookie, int order) throws IOException {
		String extension = imageExtension(coverUrl);
		WorkMediaResource source = resource(order, WorkMediaResource.Type.IMAGE, coverUrl, extension);
		Path destination = request.getOutputDirectory().resolve(safeName(metadata.getWorkId()) + "." + extension);
		logResourceDiagnostic(metadata, source);
		Path local = gateway.download(source, destination, cookie);
		return new WorkMediaResource(order, WorkMediaResource.Type.IMAGE, coverUrl, local, extension,
				source.getRequestHeaders());
	}

	private WorkMediaResource retryCoverFromFreshDetail(WorkMetadata metadata, WorkDownloadRequest request,
			String cookie, int order, IOException firstError) {
		try {
			String freshRaw;
			boolean useDtk = dataProviderService != null && (dataProviderService.isDtkOnly()
					|| (dataProviderService.isAuto() && !cookieService.hasConfiguredDouyinCookie()));
			if (useDtk) {
				if (!com.flower.spirit.config.Global.dtkDetailRefreshEnabled) return null;
				freshRaw = dataProviderService.current().fetchWorkData(metadata.getWorkId());
			} else {
				try {
					freshRaw = gateway.fetch(metadata.getWorkId(), cookie);
				} catch (IOException f2Error) {
					if (dataProviderService == null || !dataProviderService.isAuto()) throw f2Error;
					freshRaw = dataProviderService.fetchDtkWorkData(metadata.getWorkId());
				} catch (RuntimeException f2Error) {
					if (!dataProviderService.isAuto() || !dataProviderService.shouldFailover(f2Error)) throw f2Error;
					freshRaw = dataProviderService.fetchDtkWorkData(metadata.getWorkId());
				}
			}
			WorkMetadata refreshed = parseRaw(freshRaw, metadata.getWorkId(), metadata.getOriginalAddress(),
					metadata.getSourceUrl());
			if (!metadata.getWorkId().equals(refreshed.getWorkId())
					|| refreshed.getContentType() != WorkContentType.VIDEO) {
				logger.warn("[DouyinMedia] refreshed cover identity/type mismatch workId={}", metadata.getWorkId());
				return null;
			}
			String freshCoverUrl = refreshed.getCoverUrl();
			if (sourceUrlIsBlank(freshCoverUrl)
					|| (!sourceUrlIsBlank(metadata.getCoverUrl()) && freshCoverUrl.equals(metadata.getCoverUrl()))) {
				logger.warn("[DouyinMedia] no replacement cover URL workId={} refreshReason={}", metadata.getWorkId(),
						firstError == null ? "missing-initial-url" : "stale-initial-url");
				return null;
			}
			try {
				WorkMediaResource cover = downloadCover(refreshed, freshCoverUrl, request, cookie, order);
				logger.info("[DouyinMedia] refreshed cover downloaded workId={}", metadata.getWorkId());
				return cover;
			} catch (IOException retryError) {
				if (reportRisk(cookie, retryError.getMessage())) {
					throw new DouyinGlobalCooldownException(
							riskFailureMessage(retryError.getMessage(), "cover download"),
							cookieService.douyinGlobalRiskCooldownRetryAt(Duration.ofSeconds(5)));
				}
				logger.warn("[DouyinMedia] refreshed cover download failed workId={} category={}", metadata.getWorkId(),
						isStaleMediaError(retryError) ? "stale-url" : "request-failed");
				return null;
			}
		} catch (IOException refreshError) {
			if (reportRisk(cookie, refreshError.getMessage())) {
				throw new DouyinGlobalCooldownException(
						riskFailureMessage(refreshError.getMessage(), "cover refresh"),
							cookieService.douyinGlobalRiskCooldownRetryAt(Duration.ofSeconds(5)));
			}
			logger.warn("[DouyinMedia] cover refresh failed workId={} category=request-failed", metadata.getWorkId());
			return null;
		} catch (RuntimeException refreshError) {
			if (refreshError instanceof DouyinGlobalCooldownException cooldown) throw cooldown;
			logger.warn("[DouyinMedia] cover refresh failed workId={} category=provider-error", metadata.getWorkId());
			return null;
		}
	}

	private boolean sourceUrlIsBlank(String value) {
		return value == null || value.trim().isEmpty();
	}

	private void logResourceDiagnostic(WorkMetadata metadata, WorkMediaResource resource) {
		String value = resource == null ? null : resource.getSourceUrl();
		try {
			URI uri = value == null ? null : URI.create(value);
			logger.info("[DouyinMedia] resource workId={} order={} type={} urlPresent={} scheme={} host={} "
					+ "queryPresent={}", metadata.getWorkId(), resource.getOrder(), resource.getType(),
					value != null && !value.isBlank(), uri == null ? null : uri.getScheme(),
					uri == null ? null : uri.getHost(), uri != null && uri.getQuery() != null);
		} catch (RuntimeException error) {
			logger.warn("[DouyinMedia] resource URL diagnostic failed workId={} order={} type={} reason={}",
					metadata.getWorkId(), resource.getOrder(), resource.getType(), error.getClass().getSimpleName());
		}
	}

	private boolean isStaleMediaError(IOException error) {
		String message = error == null || error.getMessage() == null ? ""
				: error.getMessage().toLowerCase(java.util.Locale.ROOT);
		return message.contains("http 403") || message.contains("http 404") || message.contains("http 410")
				|| message.contains("http/1.1 403") || message.contains("http/1.1 404")
				|| message.contains("status=403") || message.contains("status=404")
				|| message.contains("status=410") || message.contains("upstream challenge")
				|| message.contains("unexpected content")
				|| message.contains("non-media content") || message.contains("response was empty");
	}

	private boolean isHttp404(IOException error) {
		String message = error == null || error.getMessage() == null ? ""
				: error.getMessage().toLowerCase(java.util.Locale.ROOT);
		return message.contains("http 404") || message.contains("http/1.1 404") || message.contains("status=404");
	}

	private String safeUrl(String value) {
		if (value == null) return null;
		int query = value.indexOf('?');
		return query < 0 ? value : value.substring(0, query) + "?[redacted]";
	}

	@Override
	public void postProcessDownloaded(WorkMetadata metadata, Path outputDirectory,
			List<WorkMediaResource> downloadedResources) {
		if (!Global.getGeneratenfo || metadata.getContentType() != WorkContentType.VIDEO) return;
		String cover = downloadedResources.stream().filter(value -> value.getType() == WorkMediaResource.Type.IMAGE)
				.map(value -> value.getLocalPath().getFileName().toString()).findFirst().orElse(metadata.getCoverUrl());
		EmbyMetadataGenerator.createDouNfo(metadata.getAuthorName(), metadata.getAuthorId(), metadata.getAuthorAvatar(),
				metadata.getPublishTime(), metadata.getWorkId(), metadata.getTitle(), metadata.getDescription(), cover,
				outputDirectory.toString());
	}

	WorkMetadata parseRaw(String raw, String fallbackWorkId, String originalInput, String resolvedUrl) {
		JSONObject root = parseObject(raw);
		JSONObject detail = DouUtil.findAwemeDetail(root);
		if (detail == null) {
			throw new WorkMetadataValidationException("Douyin response has no aweme detail");
		}
		String workId = firstText(detail.getString("aweme_id"), fallbackWorkId);
		JSONObject author = detail.getJSONObject("author");
		String secUid = author == null ? null : author.getString("sec_uid");
		String uid = author == null ? null : author.getString("uid");
		String authorId = AuthorIdentityUtil.canonicalAuthorUid("douyin", uid, secUid);
		List<WorkMediaResource> resources = new ArrayList<>();
		JSONArray images = detail.getJSONArray("images");
		boolean hasImages = images != null && !images.isEmpty();
		boolean hasImageResource = false;
		boolean hasVideoResource = false;
		if (hasImages) {
			for (int i = 0; i < images.size(); i++) {
				JSONObject item = images.getJSONObject(i);
				JSONObject itemVideo = item == null ? null : item.getJSONObject("video");
				if (itemVideo != null) {
					String url = videoMediaUrl(itemVideo.getJSONObject("play_addr"));
					if (url == null) {
						logger.warn("[DouyinMedia] parsed resource missing workId={} order={} type=VIDEO "
								+ "videoObjectPresent=true playAddrPresent={}", workId,
								 i, itemVideo.getJSONObject("play_addr") != null);
						throw new WorkMetadataValidationException("Douyin mixed item has no video URL");
					}
					resources.add(resource(i, WorkMediaResource.Type.VIDEO, url, "mp4"));
					hasVideoResource = true;
				} else {
					String url = mediaUrl(item);
					if (url == null) {
						logger.warn("[DouyinMedia] parsed resource missing workId={} order={} type=IMAGE "
								+ "imageObjectPresent={}", workId, i, item != null);
						throw new WorkMetadataValidationException("Douyin image item has no image URL");
					}
					resources.add(resource(i, WorkMediaResource.Type.IMAGE, url, imageExtension(url)));
					hasImageResource = true;
				}
			}
		} else {
			JSONObject video = detail.getJSONObject("video");
			String url = video == null ? null : videoMediaUrl(video.getJSONObject("play_addr"));
			if (url == null && video != null) url = videoMediaUrl(video.getJSONObject("download_addr"));
			if (url == null && video != null) url = videoMediaUrl(video);
			if (url == null) {
				JSONArray playAddresses = detail.getJSONArray("video_play_addr");
				url = videoMediaUrl(playAddresses);
				logger.warn("[DouyinMedia] parsed resource missing workId={} type=VIDEO videoObjectPresent={} "
						+ "playAddrPresent={} normalizedPlayAddrCount={}", workId, video != null,
						url != null,
						playAddresses == null ? 0 : playAddresses.size());
				if (url == null) throw new WorkMetadataValidationException("Douyin video has no playable URL");
			}
			resources.add(resource(0, WorkMediaResource.Type.VIDEO, url, "mp4"));
			hasVideoResource = true;
		}

		WorkContentType contentType = hasImages
				? (hasImageResource && !hasVideoResource ? WorkContentType.GRAPHIC : WorkContentType.MIXED)
				: WorkContentType.VIDEO;
		JSONObject music = detail.getJSONObject("music");
		String musicUrl = music == null ? null : mediaUrlValue(music.get("play_url"));
		if (musicUrl != null && (contentType == WorkContentType.GRAPHIC || contentType == WorkContentType.MIXED)) {
			resources.add(resource(resources.size(), WorkMediaResource.Type.AUDIO, musicUrl, "mp3"));
		}
		String sourceUrl = contentType == WorkContentType.VIDEO
				? DouyinSourceUrlUtil.video(workId)
				: firstText(DouyinSourceUrlUtil.graphic(authorId, workId), DouyinSourceUrlUtil.note(workId));
		logger.info("[DouyinMedia] parsed workId={} contentType={} resourceCount={} videoResources={} imageResources={}",
				workId, contentType, resources.size(), hasVideoResource, hasImageResource);
		return WorkMetadata.builder()
				.platform(PlatformCatalog.requireByKey("douyin"))
				.workId(workId)
				.contentType(contentType)
				.title(detail.getString("desc"))
				.description(detail.getString("desc"))
				.authorId(authorId)
				.authorUsername(author == null ? null : author.getString("unique_id"))
				.authorName(author == null ? null : author.getString("nickname"))
				.authorAvatar(DouUtil.extractAvatar(author))
				.authorHomepage(AuthorIdentityUtil.douyinHomepage(authorId))
				.authorSignature(author == null ? null : author.getString("signature"))
				.publishTime(detail.getString("create_time"))
				.sourceUrl(firstText(sourceUrl, resolvedUrl))
				.originalAddress(originalInput)
				.coverUrl(coverUrl(detail, images))
				.mediaResources(resources)
				.rawMetadata(root.toJSONString())
				.build();
	}

	private WorkMediaResource resource(int order, WorkMediaResource.Type type, String url, String extension) {
		return new WorkMediaResource(order, type, url, null, extension,
				Map.of("Referer", DouUtil.referer, "User-Agent", DouUtil.ua));
	}

	private String coverUrl(JSONObject detail, JSONArray images) {
		JSONObject video = detail.getJSONObject("video");
		if (video != null) {
			String cover = mediaUrlValue(video.get("cover"));
			if (cover == null) cover = mediaUrlValue(video.get("origin_cover"));
			if (cover != null) return cover;
		}
		String cover = mediaUrlValue(detail.get("cover"));
		if (cover == null) cover = mediaUrlValue(detail.get("origin_cover"));
		if (cover == null) cover = firstText(detail, "cover_url", "coverUrl", "thumbnail", "thumbnail_url");
		if (cover != null) return cover;
		return images == null || images.isEmpty() ? null : mediaUrl(images.getJSONObject(0));
	}

	/** Accepts the equivalent cover shapes returned by F2 and DTK. */
	private String mediaUrlValue(Object value) {
		if (value instanceof JSONObject object) return mediaUrl(object);
		if (value instanceof JSONArray array) {
			for (int i = array.size() - 1; i >= 0; i--) {
				String candidate = mediaUrlValue(array.get(i));
				if (candidate != null) return candidate;
			}
			return null;
		}
		if (value instanceof String text) return text.isBlank() ? null : text.trim();
		return value == null ? null : mediaUrlValue(String.valueOf(value));
	}

	private String firstText(JSONObject source, String... keys) {
		if (source == null || keys == null) return null;
		for (String key : keys) {
			if (key == null) continue;
			String value = source.getString(key);
			if (value != null && !value.isBlank()) return value.trim();
		}
		return null;
	}

	private String mediaUrl(JSONObject object) {
		if (object == null) return null;
		JSONArray urls = object.getJSONArray("url_list");
		if (urls == null || urls.isEmpty()) urls = object.getJSONArray("urls");
		if (urls == null || urls.isEmpty()) {
			Object download = object.get("download_url_list");
			if (download instanceof JSONObject value) urls = value.getJSONArray("url_list");
			if (download instanceof JSONArray value) urls = value;
		}
		if (urls == null || urls.isEmpty()) {
			String direct = object.getString("url");
			return direct == null || direct.isBlank() ? null : direct;
		}
		for (int i = urls.size() - 1; i >= 0; i--) {
			String value = urls.getString(i);
			if (value != null && !value.isBlank()) return value;
		}
		return null;
	}

	/** Select a playable URL, excluding image CDN URLs that can appear in malformed list snapshots. */
	private String videoMediaUrl(JSONObject object) {
		if (object == null) return null;
		JSONArray urls = object.getJSONArray("url_list");
		if (urls == null || urls.isEmpty()) urls = object.getJSONArray("urls");
		if (urls == null || urls.isEmpty()) {
			Object download = object.get("download_url_list");
			if (download instanceof JSONObject value) urls = value.getJSONArray("url_list");
			if (download instanceof JSONArray value) urls = value;
		}
		if (urls == null || urls.isEmpty()) {
			String direct = object.getString("url");
			if (direct == null || direct.isBlank() || isLikelyImageUrl(direct)) direct = firstVideoText(object,
					"download_url", "downloadUrl", "play_url", "playUrl", "no_watermark", "noWatermark", "video_url", "videoUrl");
			return direct == null || direct.isBlank() || isLikelyImageUrl(direct) ? null : direct.trim();
		}
		return videoMediaUrl(urls);
	}

	private String videoMediaUrl(JSONArray urls) {
		if (urls == null || urls.isEmpty()) return null;
		for (int i = urls.size() - 1; i >= 0; i--) {
			String value = urls.getString(i);
			if (value != null && !value.isBlank() && !isLikelyImageUrl(value)) return value;
		}
		return null;
	}

	private String firstVideoText(JSONObject object, String... keys) {
		if (object == null || keys == null) return null;
		for (String key : keys) {
			String value = object.getString(key);
			if (value != null && !value.isBlank() && !isLikelyImageUrl(value)) return value.trim();
		}
		return null;
	}

	private boolean isLikelyImageUrl(String value) {
		if (value == null || value.isBlank()) return false;
		try {
			URI uri = URI.create(value.trim());
			String host = uri.getHost();
			String path = uri.getPath();
			String normalizedPath = path == null ? "" : path.toLowerCase(java.util.Locale.ROOT);
			return (host != null && host.toLowerCase(java.util.Locale.ROOT).endsWith(".douyinpic.com"))
					|| normalizedPath.matches(".*\\.(?:avif|bmp|gif|heic|heif|jpe?g|png|webp)$");
		} catch (IllegalArgumentException ignored) {
			return false;
		}
	}

	private JSONObject parseObject(String raw) {
		if (raw == null || raw.trim().isEmpty()) {
			throw new WorkMetadataValidationException("Douyin returned no metadata");
		}
		try {
			JSONObject object = JSONObject.parseObject(raw);
			if (object == null) throw new IllegalArgumentException();
			return object;
		} catch (RuntimeException e) {
			throw new WorkMetadataValidationException("Douyin returned invalid metadata", e);
		}
	}

	private String requireCookie(String purpose) {
		String leased = operationCookie.get();
		if (leased != null && !leased.isBlank()) return leased;
		if (!cookieService.hasConfiguredDouyinCookie()) {
			throw new WorkMetadataValidationException("Douyin cookie is not configured");
		}
		String cookie = cookieService.currentDouyinCookie(purpose);
		if (cookie == null || cookie.trim().isEmpty()) {
			if (cookieService.isDouyinGlobalRiskCooldownActive()) {
				throw new DouyinGlobalCooldownException("Douyin global cooldown is active",
						cookieService.douyinGlobalRiskCooldownRetryAt(Duration.ofSeconds(5)));
			}
			throw new WorkMetadataValidationException("Douyin cookie is not configured");
		}
		return cookie;
	}

	private boolean reportRisk(String cookie, String signal) {
		if (cookieService.isRiskSignal(signal)) {
			return cookieService.reportRisk("抖音", cookie, signal);
		}
		return false;
	}

	private String riskFailureMessage(String signal, String operation) {
		String lower = signal == null ? "" : signal.toLowerCase(java.util.Locale.ROOT);
		if (lower.contains("429") || lower.contains("too many requests")
				|| lower.contains("rate limit") || lower.contains("ratelimit")) {
			return "Douyin upstream rate limit rejected " + operation + " (HTTP 429)";
		}
		return "Douyin authentication or risk control rejected " + operation;
	}

	private String extension(WorkMediaResource source) {
		if (source.getExpectedExtension() != null) return source.getExpectedExtension();
		if (source.getType() == WorkMediaResource.Type.IMAGE) return "jpg";
		return source.getType() == WorkMediaResource.Type.AUDIO ? "mp3" : "mp4";
	}

	private String imageExtension(String url) {
		String path;
		try {
			path = URI.create(url).getPath();
		} catch (RuntimeException error) {
			path = url;
		}
		String lower = path == null ? "" : path.toLowerCase(java.util.Locale.ROOT);
		int dot = lower.lastIndexOf('.');
		if (dot < 0) return "jpg";
		String extension = lower.substring(dot + 1);
		return switch (extension) {
			case "jpeg", "jpg", "png", "webp", "gif" -> extension;
			default -> "jpg";
		};
	}

	private String safeName(String value) {
		String safe = value == null ? "douyin-work" : value.replaceAll("[^a-zA-Z0-9._-]", "_");
		return safe.isEmpty() ? "douyin-work" : safe;
	}

	private String firstText(String first, String second) {
		return first != null && !first.trim().isEmpty() ? first.trim()
				: second == null || second.trim().isEmpty() ? null : second.trim();
	}

	static Gateway systemGateway() {
		return new Gateway() {
			@Override public String resolve(String url) throws IOException {
				return DouUtil.resolveWorkUrl(url);
			}
			@Override public String fetch(String workId, String cookie) throws IOException {
				String raw = DouUtil.fetchWorkDataJson(workId, cookie);
				if (raw == null) throw new IOException("empty f2 work response");
				return raw;
			}
			@Override public Path download(WorkMediaResource source, Path destination, String cookie) throws IOException {
				return HttpMediaDownloader.download(source.getSourceUrl(), destination, cookie,
						source.getRequestHeaders(), source.getType());
			}
		};
	}

	interface Gateway {
		String resolve(String url) throws IOException;
		String fetch(String workId, String cookie) throws IOException;
		Path download(WorkMediaResource source, Path destination, String cookie) throws IOException;
	}
}
