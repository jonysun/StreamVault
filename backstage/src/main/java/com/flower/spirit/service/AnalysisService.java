package com.flower.spirit.service;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.flower.spirit.common.AjaxEntity;
import com.flower.spirit.config.Global;
import com.flower.spirit.config.PlatformAdapterProperties;
import com.flower.spirit.dao.VideoDataDao;
import com.flower.spirit.entity.ProcessHistoryEntity;
import com.flower.spirit.entity.VideoDataEntity;
import com.flower.spirit.executor.HongShuExecutor;
import com.flower.spirit.executor.WeiBoExecutor;
import com.flower.spirit.platform.PlatformResolver;
import com.flower.spirit.platform.WorkContentType;
import com.flower.spirit.platform.WorkMediaResource;
import com.flower.spirit.platform.WorkMetadata;
import com.flower.spirit.utils.Aria2Util;
import com.flower.spirit.utils.BiliUtil;
import com.flower.spirit.utils.DateUtils;
import com.flower.spirit.utils.DouUtil;
import com.flower.spirit.utils.DouyinSourceUrlUtil;
import com.flower.spirit.utils.AuthorIdentityUtil;
import com.flower.spirit.utils.EmbyMetadataGenerator;
import com.flower.spirit.utils.FileUtil;
import com.flower.spirit.utils.FileNameTemplateUtil;
import com.flower.spirit.utils.HttpUtil;
import com.flower.spirit.utils.JsonChunkParser;
import com.flower.spirit.utils.KuaishouParser;
import com.flower.spirit.utils.KuaishouParser.VideoInfo;
import com.flower.spirit.utils.StringUtil;
import com.flower.spirit.utils.URLUtil;
import com.flower.spirit.utils.XiaohongshuParser;
import com.flower.spirit.utils.YtDlpUtil;
import com.flower.spirit.utils.sendNotify;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.annotation.PreDestroy;
/**
 * @author flower
 *         废弃 重写
 */
@Service
public class AnalysisService {

	@Autowired
	private VideoDataDao videoDataDao;

	@Autowired
	private HlsTranscodeService hlsTranscodeService;

	private Logger logger = LoggerFactory.getLogger(AnalysisService.class);
	private static final int DOMESTIC_QUEUE_CAPACITY = 100;
	private static final int BILIBILI_QUEUE_CAPACITY = 50;
	private static final int YTDLP_QUEUE_CAPACITY = 100;

	@Autowired
	private ProcessHistoryService processHistoryService;

	// private ExecutorService steamcmd = Executors.newFixedThreadPool(1);

	private ExecutorService domestic = new ThreadPoolExecutor(1, 5, 60L, TimeUnit.SECONDS,
			new ArrayBlockingQueue<>(DOMESTIC_QUEUE_CAPACITY));

	private ExecutorService bilibili = new ThreadPoolExecutor(1, 3, 60L, TimeUnit.SECONDS,
			new ArrayBlockingQueue<>(BILIBILI_QUEUE_CAPACITY));

	private ExecutorService ytdlp = new ThreadPoolExecutor(1, 5, 60L, TimeUnit.SECONDS,
			new ArrayBlockingQueue<>(YTDLP_QUEUE_CAPACITY));
	
	@Autowired
	private WeiBoExecutor weiBoExecutor;
	
	@Autowired
	private HongShuExecutor hongShuExecutor;

	@Autowired
	private AuthorProfileService authorProfileService;

	@Autowired
	private PlatformCookieService platformCookieService;

	@Autowired
	private BlockedWorkService blockedWorkService;

	@Autowired
	private PlatformResolver platformResolver;

	@Autowired
	private DouyinDataProviderService douyinDataProviderService;

	@Autowired
	private PlatformAdapterProperties platformAdapterProperties;

	@Autowired
	private WorkIngestService workIngestService;

	@Autowired
	private DirectDownloadQueueService directDownloadQueueService;

	@Autowired
	private RawPayloadService rawPayloadService;


	/**
	 * 解析资源
	 * 
	 * @param token
	 * @param video
	 * @throws Exception
	 */
	public void processingVideos(String token, String video) throws Exception {
		submitProcessingVideos(token, video);
	}

	public SubmissionResult submitProcessingVideos(String token, String video) throws Exception {
		return submitProcessingVideos(token, video, DirectDownloadSource.SINGLE_LINK.name(), null, null, null);
	}

	public SubmissionResult submitProcessingVideos(String token, String video, String sourceType, String title,
			String author, String batchId) throws Exception {
		if (!Objects.equals(token, Global.apptoken) || StringUtils.isBlank(video) || video.length() < 5) {
			return new SubmissionResult(null, resolvedPlatformKey(video), "persistent", "rejected");
		}
		DirectDownloadEnqueueResult queued = directDownloadQueueService.enqueue(video, sourceType, title, author,
				batchId);
		return new SubmissionResult(queued.historyId(), resolvedPlatformKey(video), "persistent",
				queued.created() ? "queued" : "duplicate");
	}

	public void executeQueuedDownload(String video, Integer historyId) throws Exception {
		if (StringUtils.isBlank(video) || video.length() < 5) {
			throw new IllegalArgumentException("Download URL is required");
		}
		PlatformResolver.Resolution resolution = platformResolver.resolve(video).orElse(null);
		if (resolution != null && platformAdapterProperties.useNewAdapter(resolution.platform().getKey())
				&& !requiresLegacyAria2(resolution.platform().getKey())) {
			workIngestService.ingest(video, this::adapterOutputDirectory, false, historyId);
			return;
		}
		executeLegacyDownloadNow(video, historyId);
	}

	private void executeLegacyDownloadNow(String video, Integer historyId) throws Exception {
		String platform = getPlatform(video);
		String url = getUrl(video);
		if (platform == null || StringUtils.isBlank(url)) {
			throw new IllegalArgumentException("Unsupported or invalid download URL");
		}
		if (!videoDataDao.findByOriginaladdress(url).isEmpty()) {
			processHistoryService.markProcessLog(historyId, "COMPLETED", "Duplicate media already exists");
			return;
		}
		switch (platform) {
		case "哔哩哔哩" -> bilivideo(platform, url);
		case "抖音" -> dyvideo(platform, url, historyId);
		case "YouTube" -> YouTube(platform, url);
		case "instagram" -> instagram(platform, url);
		case "twitter" -> twitter(platform, url);
		case "快手" -> kuaishou(platform, url);
		case "微博" -> weibo(platform, url);
		case "小红书" -> xiaohongshu(platform, url);
		default -> {
			if (!"1".equals(Global.ytdlpmode)) {
				throw new IllegalArgumentException("Unsupported platform: " + platform);
			}
			processByYtdlp(url);
		}
		}
	}

	private boolean requiresLegacyAria2(String platformKey) {
		return "a2".equalsIgnoreCase(Global.downtype) && ("douyin".equals(platformKey)
				|| "bilibili".equals(platformKey) || "kuaishou".equals(platformKey));
	}

	void processingVideosLegacy(String token, String video) throws Exception {
		ProcessHistoryEntity history = null;
		if (null == token || !token.equals(Global.apptoken)) {
			logger.error("无效的token");
			return;
		}
		if (StringUtils.isBlank(video) || video.length() < 5) {
		    logger.error("提交了一个错误的链接地址");
		    return;
		}
		if (Global.isDownloadPaused()) {
			logger.info("下载任务已暂停，跳过提交：{}", video);
			return;
		}
		logger.info("解析开始~原地址:" + video);
		String platform = this.getPlatform(video);
		String url = this.getUrl(video);
		history = processHistoryService.saveProcess(null, url, platform, "已提交，等待调度线程执行");
		//通过url 进行简易的模式拦截  重复提交的问题
		List<VideoDataEntity> videoListData = videoDataDao.findByOriginaladdress(url);
		if(videoListData.size()>0) {
			 logger.error("当前提交的链接已在媒体库中存在,本链接不下载");
			if (history != null && history.getId() != null) {
				processHistoryService.markProcessLog(history.getId(), "执行完毕", "重复链接，媒体库已存在，跳过下载");
			}
			 return;
		}
		final Integer historyId = history != null ? history.getId() : null;
		Map<String, Runnable> platformHandlers = new HashMap<>();
		platformHandlers.put("哔哩", () -> executeTask(bilibili, historyId, "已入哔哩线程池队列", () -> this.bilivideo(platform, url)));
		platformHandlers.put("抖音", () -> executeTask(domestic, historyId, "已入国内线程池队列", () -> this.dyvideo(platform, url, historyId)));
		platformHandlers.put("YouTube", () -> executeTask(ytdlp, historyId, "已入yt-dlp线程池队列", () -> this.YouTube(platform, url)));
		platformHandlers.put("instagram", () -> executeTask(ytdlp, historyId, "已入yt-dlp线程池队列", () -> this.instagram(platform, url)));
		platformHandlers.put("twitter", () -> executeTask(ytdlp, historyId, "已入yt-dlp线程池队列", () -> this.twitter(platform, url)));
		platformHandlers.put("快手", () -> executeTask(domestic, historyId, "已入国内线程池队列", () -> this.kuaishou(platform, url)));
		platformHandlers.put("微博", () -> executeTask(domestic, historyId, "已入国内线程池队列", () -> this.weibo(platform, url)));
		platformHandlers.put("小红书", () -> executeTask(domestic, historyId, "已入国内线程池队列", () -> this.xiaohongshu(platform, url)));
		// 获取并执行对应平台的处理逻辑
		Runnable handler = platformHandlers.get(platform);
		if (handler != null) {
			handler.run();
		} else {
			logger.info("不支持的平台类型: " + platform);
			if (Global.ytdlpmode.equals("1")) {
				// 此处交由ytdlp 全量操作,不建议使用
				logger.info("已启动全量模式-全交由yt-dlp解析");
				if (historyId != null) {
					processHistoryService.markProcessLog(historyId, "已提交未执行", "平台未命中内置解析，已转交yt-dlp全量模式队列");
				}
			executeTask(ytdlp, historyId, null, () -> {
					try {
						processByYtdlp(url);
					} catch (Exception e) {
						logger.error("yt-dlp处理异常", e);
					}
				});
			} else if (historyId != null) {
				processHistoryService.markProcessLog(historyId, "执行完毕", "平台不受支持且未开启yt-dlp全量模式，未执行下载");
			}

		}
	}

	private String resolvedPlatformKey(String input) {
		if (platformResolver == null) return null;
		return platformResolver.resolve(input).map(value -> value.platform().getKey()).orElse(null);
	}

	private ExecutorService executorFor(String platformKey) {
		if ("bilibili".equals(platformKey)) return bilibili;
		if ("youtube".equals(platformKey) || "twitter".equals(platformKey)
				|| "instagram".equals(platformKey) || "tiktok".equals(platformKey)
				|| "generic".equals(platformKey)) {
			return ytdlp;
		}
		return domestic;
	}

	private Path adapterOutputDirectory(WorkMetadata metadata) {
		String platform = metadata.getPlatformDisplayName() == null
				? metadata.getPlatformKey() : metadata.getPlatformDisplayName();
		String filename = FileNameTemplateUtil.resolveFileName(metadata.getTitle(), metadata.getWorkId(),
				metadata.getAuthorName(), metadata.getPublishTime(), platform);
		String directory = metadata.getContentType() == WorkContentType.VIDEO
				? FileUtil.generateDir(true, platform, true, filename, null, null)
				: FileUtil.generateDir(true, platform, filename, null, null, 0);
		return Path.of(directory);
	}

	public record SubmissionResult(Integer taskId, String platformKey, String mode, String status) {
	}

	private void xiaohongshu(String platform, String url) throws Exception {
		try {
			hongShuExecutor.dataExecutor(platform,url);
		} catch (Exception e) {
			logger.error("rednote url 解析错误,请提交对应日志 到issues", e);
			throw e;
		}
	}

	private void weibo(String platform, String url) throws IOException {
		try {
			weiBoExecutor.dataExecutor(url);
		} catch (IOException e) {
			logger.error("weibo url 解析错误,请提交对应日志 到issues", e);
			throw e;
		}
	}

	private void processByYtdlp(String url) throws Exception {
		// 先通过yt-dlp获取平台信息
		String detectedPlatform = YtDlpUtil.getPlatform(url);
		if(null!=detectedPlatform) {
			logger.info("yt-dlp检测到平台: " + detectedPlatform);
			ProcessHistoryEntity saveProcess = processHistoryService.saveProcess(null, url, detectedPlatform);
			try {
				String exec = YtDlpUtil.exec(url,FileUtil.generateDir(true,detectedPlatform, true, null, null, null), detectedPlatform,false);
//				System.out.println(exec);
				List<JSONObject> jsonObjects = JsonChunkParser.parseJsonObjects(exec);
				for (int i = 0; i < jsonObjects.size(); i++) {
					JSONObject parseObject = jsonObjects.get(i);
					String filename = parseObject.getString("filename");
					String baseName = FilenameUtils.getBaseName(filename);
					String namefix = new File(new File(filename).getParent()).getName(); 
					String dircos = FileUtil.generateDir(false, detectedPlatform, true,new File(new File(filename).getParent()).getName(), null, null);
						String description = parseObject.getString("description");
						String display_id = firstText(parseObject.getString("id"), parseObject.getString("display_id"));
					String name = new File(filename).getName();
					String coverdb = dircos + baseName + ".webp";
					String videodb = dircos + name;
					if (blockedWorkService.isBlocked(detectedPlatform, display_id, "video")) {
						continue;
					}
					VideoDataEntity videoDataEntity = new VideoDataEntity(display_id, baseName, description,detectedPlatform, coverdb, filename, videodb, url);
						rawPayloadService.storeVideoRawPayload(videoDataEntity, parseObject.toJSONString());
						videoDataEntity.setPlatformkey(detectedPlatform);
						videoDataEntity.setContenttype("video");
						videoDataEntity.setPublishtime(normalizeLegacyPublishTime(parseObject));
						videoDataEntity.setVideocover(firstText(parseObject.getString("thumbnail"),
								parseObject.getString("cover_url"), coverdb));
					videoDataEntity.setVideoauthor(parseObject.getString("uploader"));
					videoDataEntity.setAuthoruid(parseObject.getString("uploader_id"));
					videoDataEntity.setAuthorusername(parseObject.getString("uploader_id"));
						videoDataEntity.setAuthoravatar(firstText(parseObject.getString("uploader_avatar"),
								parseObject.getString("channel_avatar")));
					videoDataEntity.setAuthorhomepage(firstText(parseObject.getString("uploader_url"),
							parseObject.getString("channel_url")));
					videoDataEntity.setSourceurl(firstText(parseObject.getString("webpage_url"),
							parseObject.getString("original_url"), url));
					authorProfileService.upsertAuthor(detectedPlatform, parseObject.getString("uploader_id"), parseObject.getString("uploader_id"), parseObject.getString("uploader"), null, parseObject.getString("uploader_url"));
					VideoDataEntity saved = videoDataDao.save(videoDataEntity);
					if (saved != null && saved.getId() != null) {
						hlsTranscodeService.enqueueByIds(String.valueOf(saved.getId()));
					}
					processHistoryService.saveProcess(saveProcess.getId(), url, detectedPlatform);
					sendNotify.sendNotifyData(namefix, url, detectedPlatform);
				}
			} catch (Exception e) {
				logger.error("yt-dlp解析异常: " + e.getMessage(), e);
				throw e;
			}
			return;
		}
		throw new IllegalStateException("yt-dlp could not detect the source platform");
	}

	private void kuaishou(String platform, String url) throws IOException {
		logger.info("平台归属:" + platform);
		String kuaishouCookie = platformCookieService.currentKuaishouCookie("single_video");
		if (null != kuaishouCookie && !"".equals(kuaishouCookie)) {
			ProcessHistoryEntity saveProcess = processHistoryService.saveProcess(null, url, platform);
			try {
				VideoInfo video = KuaishouParser.parseVideo(url, kuaishouCookie);
				platformCookieService.reportSuccess("快手", kuaishouCookie);
				String title = video.getTitle();
				String coverUrl = video.getCoverUrl();
				String h265Url = video.getH265Url();
				String videoId = video.getVideoId();
				String author = video.getAuthor();
				String upload_date = video.getTimestamp() == null ? null
						: DateUtils.normalizePublishTime(String.valueOf(video.getTimestamp()));
				HashMap<String, String> header = new HashMap<String, String>();
				String filename = FileNameTemplateUtil.resolveFileName(title, videoId, author, upload_date, "快手");
				String videofile = FileUtil.generateDir(Global.down_path, Global.platform.kuaishou.name(), true,
						filename, null, null);
				String videounrealaddr = FileUtil.generateDir(false, Global.platform.kuaishou.name(), true, filename,
						null, "mp4");
				String coverunaddr = FileUtil.generateDir(false, Global.platform.kuaishou.name(), true, filename, null,
						"jpg");
				String coverfile = filename + ".jpg";
				if (Global.downtype.equals("a2")) {
					Aria2Util.sendMessage(Global.a2_link,
							Aria2Util.createDouparameter(h265Url,
									FileUtil.generateDir(Global.down_path, Global.platform.kuaishou.name(), true,
											filename, null, null),
									filename + ".mp4", Global.a2_token, kuaishouCookie));
				}
				header.put("User-Agent", KuaishouParser.USER_AGENT);
				header.put("cookie", kuaishouCookie);
				if (Global.downtype.equals("http")) {
					// 内置下载器
					videofile = FileUtil.generateDir(true, Global.platform.kuaishou.name(), true, filename, null, null);
					HttpUtil.downloadFileWithOkHttp(h265Url, filename + ".mp4", videofile, header);
				}
				String coverdir = FileUtil.generateDir(true, Global.platform.kuaishou.name(), true, filename, null,
						null);
				HttpUtil.downloadFileWithOkHttp(coverUrl, coverfile, coverdir, header);
				// 生成元数据
				if (Global.getGeneratenfo) {
						EmbyMetadataGenerator.createKuaiNfo(author, author, upload_date, videoId, title, title, coverfile,
							videofile);
				}
				videofile = videofile+filename + ".mp4";
				if (blockedWorkService.isBlocked(platform, videoId, "video")) {
					return;
				}
				VideoDataEntity videoDataEntity = new VideoDataEntity(videoId, title, title, platform, coverunaddr,
						videofile,
						videounrealaddr, url);
					rawPayloadService.storeVideoRawPayload(videoDataEntity, JSONObject.toJSONString(video));
					videoDataEntity.setPlatformkey("kuaishou");
					videoDataEntity.setContenttype("video");
					videoDataEntity.setPublishtime(video.getTimestamp() == null ? null
							: DateUtils.normalizePublishTime(String.valueOf(video.getTimestamp())));
				videoDataEntity.setVideoauthor(author);
				videoDataEntity.setAuthoruid(video.getAuthorId());
				videoDataEntity.setAuthorusername(video.getAuthorId());
				videoDataEntity.setAuthoravatar(video.getAuthorAvatar());
				videoDataEntity.setAuthorhomepage(video.getAuthorHomepage());
				videoDataEntity.setSourceurl(firstText(video.getSourceUrl(), url));
				authorProfileService.upsertAuthor(platform, video.getAuthorId(), video.getAuthorId(), author, coverUrl, url);
				VideoDataEntity saved = videoDataDao.save(videoDataEntity);
				if (saved != null && saved.getId() != null) {
					hlsTranscodeService.enqueueByIds(String.valueOf(saved.getId()));
				}
				processHistoryService.saveProcess(saveProcess.getId(), url, platform);
				sendNotify.sendNotifyData(title, url, platform);
				logger.info("下载流程结束");
			} catch (IOException e) {
				if (platformCookieService.isRiskSignal(e.getMessage())) {
					platformCookieService.reportRisk("快手", kuaishouCookie, e.getMessage());
				}
				// 失败
				sendNotify.sendNotifyError(url, platform, e.getMessage());
				throw e;
			}

		} else {
			throw new IllegalStateException(platform + " cookie is not configured");
		}

	}

	/**
	 * 在指定线程池中执行任务并处理异常
	 * 
	 * @param executor 线程池
	 * @param task     要执行的任务
	 */
	private boolean executeTask(ExecutorService executor, Integer historyId, String queueLog, ExceptionRunnable task) {
		return executeTask(executor, historyId, queueLog, false, task);
	}

	private boolean executeTask(ExecutorService executor, Integer historyId, String queueLog,
			boolean taskManagesHistory, ExceptionRunnable task) {
		if (Global.isDownloadPaused()) {
			logger.info("下载任务已暂停，未进入执行队列 historyId={}", historyId);
			processHistoryService.markProcessLog(historyId, "已暂停", "下载任务已暂停，未进入执行队列");
			return false;
		}
		if (historyId != null && StringUtils.isNotBlank(queueLog)) {
			processHistoryService.markProcessLog(historyId, "已提交未执行", queueLog);
		}
		try {
			executor.execute(() -> {
				try {
					task.run();
					if (!taskManagesHistory) processHistoryService.completePlatformProcess(historyId);
				} catch (Exception e) {
					logger.error("任务执行失败: " + e.getMessage(), e);
					if (!taskManagesHistory) {
						processHistoryService.failPlatformProcess(historyId, "EXECUTING", e.getMessage());
					}
				}
			});
			return true;
		} catch (RejectedExecutionException e) {
			logger.warn("任务队列已满，拒绝新任务 historyId={}", historyId);
			processHistoryService.failPlatformProcess(historyId, "REJECTED", "task queue is full");
			return false;
		}
	}

	@PreDestroy
	public void shutdownExecutors() {
		shutdownExecutor(domestic, "domestic");
		shutdownExecutor(bilibili, "bilibili");
		shutdownExecutor(ytdlp, "ytdlp");
	}

	private void shutdownExecutor(ExecutorService executor, String name) {
		if (executor == null) {
			return;
		}
		executor.shutdown();
		try {
			if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
				executor.shutdownNow();
			}
		} catch (InterruptedException e) {
			executor.shutdownNow();
			Thread.currentThread().interrupt();
			logger.warn("线程池关闭被中断: {}", name);
		}
	}

	/**
	 * 可抛出异常的Runnable接口
	 */
	@FunctionalInterface
	private interface ExceptionRunnable {
		void run() throws Exception;
	}

	/**
	 * 获取线程池状态信息
	 * 
	 * @return 线程池状态的Map集合
	 */
	public Map<String, Object> getThreadPoolStatus() {
		Map<String, Object> status = new HashMap<>();
		status.put("paused", Global.isDownloadPaused());
		
		// 国内平台线程池状态
		if (domestic instanceof ThreadPoolExecutor) {
			ThreadPoolExecutor domesticPool = (ThreadPoolExecutor) domestic;
			Map<String, Object> domesticStatus = new HashMap<>();
			domesticStatus.put("poolName", "国内平台线程池");
			domesticStatus.put("corePoolSize", domesticPool.getCorePoolSize());
			domesticStatus.put("maximumPoolSize", domesticPool.getMaximumPoolSize());
			domesticStatus.put("activeCount", domesticPool.getActiveCount());
			domesticStatus.put("poolSize", domesticPool.getPoolSize());
			domesticStatus.put("taskCount", domesticPool.getTaskCount());
			domesticStatus.put("completedTaskCount", domesticPool.getCompletedTaskCount());
			domesticStatus.put("queueSize", domesticPool.getQueue().size());
			domesticStatus.put("isShutdown", domesticPool.isShutdown());
			domesticStatus.put("isTerminated", domesticPool.isTerminated());
			status.put("domestic", domesticStatus);
		}
		
		// 哔哩哔哩线程池状态
		if (bilibili instanceof ThreadPoolExecutor) {
			ThreadPoolExecutor bilibiliPool = (ThreadPoolExecutor) bilibili;
			Map<String, Object> bilibiliStatus = new HashMap<>();
			bilibiliStatus.put("poolName", "哔哩哔哩线程池");
			bilibiliStatus.put("corePoolSize", bilibiliPool.getCorePoolSize());
			bilibiliStatus.put("maximumPoolSize", bilibiliPool.getMaximumPoolSize());
			bilibiliStatus.put("activeCount", bilibiliPool.getActiveCount());
			bilibiliStatus.put("poolSize", bilibiliPool.getPoolSize());
			bilibiliStatus.put("taskCount", bilibiliPool.getTaskCount());
			bilibiliStatus.put("completedTaskCount", bilibiliPool.getCompletedTaskCount());
			bilibiliStatus.put("queueSize", bilibiliPool.getQueue().size());
			bilibiliStatus.put("isShutdown", bilibiliPool.isShutdown());
			bilibiliStatus.put("isTerminated", bilibiliPool.isTerminated());
			status.put("bilibili", bilibiliStatus);
		}
		
		// YouTube等国外平台线程池状态
		if (ytdlp instanceof ThreadPoolExecutor) {
			ThreadPoolExecutor ytdlpPool = (ThreadPoolExecutor) ytdlp;
			Map<String, Object> ytdlpStatus = new HashMap<>();
			ytdlpStatus.put("poolName", "YouTube等国外平台线程池");
			ytdlpStatus.put("corePoolSize", ytdlpPool.getCorePoolSize());
			ytdlpStatus.put("maximumPoolSize", ytdlpPool.getMaximumPoolSize());
			ytdlpStatus.put("activeCount", ytdlpPool.getActiveCount());
			ytdlpStatus.put("poolSize", ytdlpPool.getPoolSize());
			ytdlpStatus.put("taskCount", ytdlpPool.getTaskCount());
			ytdlpStatus.put("completedTaskCount", ytdlpPool.getCompletedTaskCount());
			ytdlpStatus.put("queueSize", ytdlpPool.getQueue().size());
			ytdlpStatus.put("isShutdown", ytdlpPool.isShutdown());
			ytdlpStatus.put("isTerminated", ytdlpPool.isTerminated());
			status.put("ytdlp", ytdlpStatus);
		}
		return status;
	}

	private void twitter(String platform, String url) throws Exception {
		ProcessHistoryEntity saveProcess = processHistoryService.saveProcess(null, url, platform);
		try {
			String dirtemp = FileUtil.generateDir(true, Global.platform.twitter.name(), true, null, null, null);
			String exec = YtDlpUtil.exec(url, dirtemp, "twitter",true);
			List<JSONObject> jsonObjects = JsonChunkParser.parseJsonObjects(exec);
			if (jsonObjects.isEmpty()) throw new IllegalStateException("twitter downloader returned no media");
			for (int i = 0; i < jsonObjects.size(); i++) {
				JSONObject parseObject = jsonObjects.get(i);
				String filename = parseObject.getString("filename");
				String baseName = FilenameUtils.getBaseName(filename);
				String baseNameNo = baseName.replaceAll("_", " ");
				String filedoc = new File(filename).getParent();
				String namefix = new File(new File(filename).getParent()).getName(); // 先这个搞
				String dir = FileUtil.generateDir(true, Global.platform.twitter.name(), true, baseName, null, null);
				String dircos = FileUtil.generateDir(false, Global.platform.twitter.name(), true,
						new File(new File(filename).getParent()).getName(), null, null);
				// System.out.println(exec);
				// String title = parseObject.getString("title");
				String description = parseObject.getString("description");
				String display_id = firstText(parseObject.getString("id"), parseObject.getString("display_id"));
				String uploader = parseObject.getString("uploader");
				String uploader_url = parseObject.getString("uploader_url");
				String upload_date = parseObject.getString("upload_date");
				String name = new File(filename).getName();

				String coverdb = dircos + baseName + ".webp";

				String videodb = dircos + name;

				if (blockedWorkService.isBlocked(Global.platform.twitter.name(), display_id, "video")) {
					continue;
				}
				VideoDataEntity videoDataEntity = new VideoDataEntity(display_id, baseName, description,
						Global.platform.twitter.name(), coverdb, filename, videodb, url);
				rawPayloadService.storeVideoRawPayload(videoDataEntity, parseObject.toJSONString());
				videoDataEntity.setPlatformkey("twitter");
				videoDataEntity.setContenttype("video");
				videoDataEntity.setPublishtime(normalizeLegacyPublishTime(parseObject));
				videoDataEntity.setVideocover(firstText(parseObject.getString("thumbnail"), coverdb));
				videoDataEntity.setVideoauthor(uploader);
				videoDataEntity.setAuthoruid(parseObject.getString("uploader_id"));
				videoDataEntity.setAuthorusername(parseObject.getString("uploader_id"));
				videoDataEntity.setAuthoravatar(firstText(parseObject.getString("uploader_avatar"),
						parseObject.getString("author_avatar")));
				videoDataEntity.setAuthorhomepage(firstText(uploader_url, parseObject.getString("channel_url")));
				videoDataEntity.setSourceurl(firstText(parseObject.getString("webpage_url"),
						parseObject.getString("original_url"), url));
				authorProfileService.upsertAuthor(Global.platform.twitter.name(), parseObject.getString("uploader_id"), parseObject.getString("uploader_id"), uploader, null, uploader_url);
				videoDataDao.save(videoDataEntity);
				processHistoryService.saveProcess(saveProcess.getId(), url, platform);
				if (Global.getGeneratenfo) {
					EmbyMetadataGenerator.generateMetadata(namefix, safeYear(upload_date), description, "twitter",
							null, uploader, filedoc, null, uploader_url, dir + baseNameNo + ".webp");
				}
				sendNotify.sendNotifyData(namefix, url, platform);
			}
			// 已经下载完成了

			// return ;
		} catch (Exception e) {
			logger.error("twitter parse failed: {}", e.getMessage(), e);
			throw e;
		}

	}

	private void instagram(String platform, String url) throws Exception {
		ProcessHistoryEntity saveProcess = processHistoryService.saveProcess(null, url, platform);
		try {
			String dirtemp = FileUtil.generateDir(true, Global.platform.instagram.name(), true, null, null, null);
			String exec = YtDlpUtil.exec(url, dirtemp, "Instagram",true);
//			System.out.println(exec);
			// 已经下载完成了
			JSONObject parseObject = JSONObject.parseObject(exec);
			String filename = parseObject.getString("filename");
			// 先处理文件名
			// System.out.println(filename);
			String baseName = FilenameUtils.getBaseName(filename);
			String baseNameNo = baseName.replaceAll("_", " ");
			String filedoc = new File(filename).getParent();
			String namefix = new File(new File(filename).getParent()).getName(); // 先这个搞
			String dir = FileUtil.generateDir(true, Global.platform.instagram.name(), true, baseName, null, null);
			String dircos = FileUtil.generateDir(false, Global.platform.instagram.name(), true,
					new File(new File(filename).getParent()).getName(), null, null);
			String description = parseObject.getString("description");
			String display_id = firstText(parseObject.getString("id"), parseObject.getString("display_id"));
			String uploader = parseObject.getString("uploader");
			String uploader_url = parseObject.getString("uploader_url");
			String upload_date = parseObject.getString("upload_date");
			String name = new File(filename).getName();

			String coverdb = dircos + baseName + ".webp";

			String videodb = dircos + name;

			if (blockedWorkService.isBlocked(Global.platform.instagram.name(), display_id, "video")) {
				return;
			}
			VideoDataEntity videoDataEntity = new VideoDataEntity(display_id, baseName, description,
					Global.platform.instagram.name(), coverdb, filename, videodb, url);
			rawPayloadService.storeVideoRawPayload(videoDataEntity, parseObject.toJSONString());
			videoDataEntity.setPlatformkey("instagram");
			videoDataEntity.setContenttype("video");
			videoDataEntity.setPublishtime(normalizeLegacyPublishTime(parseObject));
			videoDataEntity.setVideocover(firstText(parseObject.getString("thumbnail"), coverdb));
			videoDataEntity.setVideoauthor(uploader);
			videoDataEntity.setAuthoruid(parseObject.getString("uploader_id"));
			videoDataEntity.setAuthorusername(parseObject.getString("uploader_id"));
			videoDataEntity.setAuthoravatar(firstText(parseObject.getString("uploader_avatar"),
					parseObject.getString("author_avatar")));
			videoDataEntity.setAuthorhomepage(firstText(uploader_url, parseObject.getString("channel_url")));
			videoDataEntity.setSourceurl(firstText(parseObject.getString("webpage_url"),
					parseObject.getString("original_url"), url));
			authorProfileService.upsertAuthor(Global.platform.instagram.name(), parseObject.getString("uploader_id"), parseObject.getString("uploader_id"), uploader, null, uploader_url);
			videoDataDao.save(videoDataEntity);
			processHistoryService.saveProcess(saveProcess.getId(), url, platform);
			if (Global.getGeneratenfo) {
				EmbyMetadataGenerator.generateMetadata(namefix, safeYear(upload_date), description, "instagram",
						null, uploader, filedoc, null, uploader_url, dir + baseNameNo + ".webp");
			}
			sendNotify.sendNotifyData(namefix, url, platform);
		} catch (Exception e) {
			logger.error("instagram parse failed: {}", e.getMessage(), e);
			throw e;
		}
	}

	/**
	 * 
	 * 暂时不支持 其他下载了 统一由yt-dlp下载 避免产生较多的下载碎片
	 * 
	 * @param platform
	 * @param youtube
	 * @throws Exception
	 */
	private void YouTube(String platform, String youtube) throws Exception {
		ProcessHistoryEntity saveProcess = processHistoryService.saveProcess(null, youtube, platform);
		try {
			String dirtemp = FileUtil.generateDir(true, Global.platform.youtube.name(), true, null, null, null);
			String exec = YtDlpUtil.exec(youtube, dirtemp, "youtube",true);
			List<JSONObject> jsonObjects = JsonChunkParser.parseJsonObjects(exec);
			if (jsonObjects.isEmpty()) throw new IllegalStateException("youtube downloader returned no media");
			for (int i = 0; i < jsonObjects.size(); i++) {
				JSONObject parseObject = jsonObjects.get(i);
				String filename = parseObject.getString("filename");
				// 先处理文件名
				// System.out.println(filename);
				String baseName = FilenameUtils.getBaseName(filename);
				String baseNameNo = baseName.replaceAll("_", " ");
				String filedoc = new File(filename).getParent();
				String dir = FileUtil.generateDir(true, Global.platform.youtube.name(), true, baseName, null, null);
				String namefix = new File(new File(filename).getParent()).getName(); // 先这个搞
				String dircos = FileUtil.generateDir(false, Global.platform.youtube.name(), true,
						new File(new File(filename).getParent()).getName(), null, null);
				// System.out.println(exec);
				// String title = parseObject.getString("title");
				String description = parseObject.getString("description");
				String display_id = firstText(parseObject.getString("id"), parseObject.getString("display_id"));
				String uploader = parseObject.getString("uploader");
				String uploader_url = parseObject.getString("uploader_url");
				String upload_date = parseObject.getString("upload_date");
				String name = new File(filename).getName();

				String coverdb = dircos + baseName + ".webp";

				String videodb = dircos + name;

				if (blockedWorkService.isBlocked(Global.platform.youtube.name(), display_id, "video")) {
					continue;
				}
				VideoDataEntity videoDataEntity = new VideoDataEntity(display_id, baseName, description,
						Global.platform.youtube.name(), coverdb, filename, videodb, youtube);
				rawPayloadService.storeVideoRawPayload(videoDataEntity, parseObject.toJSONString());
				videoDataEntity.setPlatformkey("youtube");
				videoDataEntity.setContenttype("video");
				videoDataEntity.setPublishtime(normalizeLegacyPublishTime(parseObject));
				videoDataEntity.setVideocover(firstText(parseObject.getString("thumbnail"), coverdb));
				videoDataEntity.setSourceurl(firstText(parseObject.getString("webpage_url"),
						parseObject.getString("original_url"), "https://www.youtube.com/watch?v=" + display_id));
				videoDataEntity.setVideoauthor(uploader);
				videoDataEntity.setAuthoruid(parseObject.getString("uploader_id"));
				videoDataEntity.setAuthorusername(parseObject.getString("uploader_id"));
				videoDataEntity.setAuthoravatar(firstText(parseObject.getString("uploader_avatar"),
						parseObject.getString("channel_avatar")));
				videoDataEntity.setAuthorhomepage(firstText(uploader_url, parseObject.getString("channel_url")));
				authorProfileService.upsertAuthor(Global.platform.youtube.name(), parseObject.getString("uploader_id"), parseObject.getString("uploader_id"), uploader, null, uploader_url);
				videoDataDao.save(videoDataEntity);
				processHistoryService.saveProcess(saveProcess.getId(), youtube, platform);
				if (Global.getGeneratenfo) {
					EmbyMetadataGenerator.generateMetadata(namefix, safeYear(upload_date), description, "youtube",
							null, uploader, filedoc, null, uploader_url, dir + baseNameNo + ".webp");
				}
				sendNotify.sendNotifyData(namefix, youtube, platform);
			}
			// return ;
		} catch (Exception e) {
			throw e;
			// logger.error(youtube+"解析异常");
		}

	}

	/**
	 * 哔哩解析
	 * 
	 * @param platform
	 * @param video
	 * @throws Exception
	 */
	public void bilivideo(String platform, String video) throws Exception {
		logger.info("开始解析哔哩哔哩视频: {}", video);
		ProcessHistoryEntity saveProcess = processHistoryService.saveProcess(null, video, platform);
		try {

			// 获取视频源信息
			List<Map<String, String>> videoStreams = BiliUtil.findVideoStreaming(video, Global.bilicookies);
			// System.out.println(videoStreams);
			if (videoStreams == null || videoStreams.isEmpty()) {
				throw new IllegalStateException("bilibili returned no downloadable streams");
			}
			logger.info("找到{}个视频流", videoStreams.size());
			for (Map<String, String> videoInfo : videoStreams) {
				String cid = videoInfo.get("cid");
				String aid = videoInfo.get("aid");
				String title = videoInfo.get("title");
				String desc = videoInfo.get("desc");
				String pic = videoInfo.get("pic");
				String videoPath = videoInfo.get("video");
				String duration = videoInfo.get("duration"); //视频秒数
				String width = videoInfo.get("width"); //视频秒数
				String height = videoInfo.get("height"); //视频秒数
				if (cid == null || cid.isEmpty() || title == null || title.isEmpty()) {
					logger.warn("视频信息不完整: cid={}, title={}", cid, title);
					continue;
				}
				// 获取owner信息
				JSONObject owner = JSONObject.parseObject(videoInfo.get("owner"));
				String upface = owner.getString("face");
				String upname = owner.getString("name");
				String upmid = owner.getString("mid");
				String ctime = videoInfo.get("ctime");
				// 直接从BiliUtil返回结果中获取文件名（BiliUtil已在下载时生成）
				String filename = videoInfo.get("filename");
				String dir = FileUtil.generateDir(true, Global.platform.bilibili.name(), true, filename, null, null);
				String dbdir = FileUtil.generateDir(false, Global.platform.bilibili.name(), true, filename, null, null);
				String coverunaddr = FileUtil.generateDir(false, Global.platform.bilibili.name(), true, filename, null,
						"jpg");
				String videounaddr = FileUtil.generateDir(false, Global.platform.bilibili.name(), true, filename, null,
						"mp4");
				// 下载封面
				try {

					HttpUtil.downBiliFromUrl(pic, filename + ".jpg", dir);
					logger.debug("封面下载完成: {}", filename);
				} catch (Exception e) {
					logger.warn("封面下载失败: {}, 原因: {}", filename, e.getMessage());
				}
				// 单视频 生成nfo文件
				if (Global.getGeneratenfo) {
					// 下载up 头像 up头像不参与数据 只参与nfo
					String uplocal ="upcover.jpg";
					HttpUtil.downBiliFromUrl(upface, uplocal, dir);
					if(null!=Global.nfonetaddr && !"".equals(Global.nfonetaddr)) {
						uplocal = Global.nfonetaddr+dbdir+uplocal+"?apptoken="+Global.readonlytoken;
					}
					EmbyMetadataGenerator.createBillNfo(upname, uplocal, upmid, ctime, cid, title, desc,
							filename + ".jpg", dir);
					
				}
				if (blockedWorkService.isBlocked(platform, cid, "video")) {
					continue;
				}
				VideoDataEntity videoDataEntity = new VideoDataEntity(cid, title, desc, platform, coverunaddr,
						videoPath, videounaddr, video);
				rawPayloadService.storeVideoRawPayload(videoDataEntity, JSONObject.toJSONString(videoInfo));
				videoDataEntity.setPlatformkey("bilibili");
				videoDataEntity.setContenttype("video");
				videoDataEntity.setPublishtime(DateUtils.normalizePublishTime(ctime));
				videoDataEntity.setVideocover(firstText(pic, coverunaddr));
				String bvid = videoInfo.get("bvid");
				if (bvid != null && !bvid.trim().isEmpty()) {
					videoDataEntity.setSourceurl("https://www.bilibili.com/video/" + bvid + "/");
				} else videoDataEntity.setSourceurl(video);
				videoDataEntity.setVideoauthor(upname);
				videoDataEntity.setAuthoruid(upmid);
				videoDataEntity.setAuthorusername(upmid);
				videoDataEntity.setAuthoravatar(upface);
				authorProfileService.upsertAuthor(platform, upmid, upmid, upname, upface,
						upmid != null && !upmid.trim().isEmpty() ? "https://space.bilibili.com/" + upmid : null);
				if(Global.danmudown && Global.biliodddmm) {
					BiliUtil.biliDanmaku("1", cid, aid, Integer.valueOf(duration), dir + File.separator+filename+".ass",title);
				    JSONObject videoInfoJson = new JSONObject();
			        videoInfoJson.put("aid", aid);
			        videoInfoJson.put("duration", duration);
			        rawPayloadService.storeVideoRawPayload(videoDataEntity, videoInfoJson.toJSONString());
					
				}
				// 建档
				
				videoDataDao.save(videoDataEntity);
				logger.info("视频 {} 处理完成", title);
				sendNotify.sendNotifyData(title, video, platform);
			}
			logger.info("哔哩哔哩视频解析下载流程结束");
		} catch (Exception e) {
			logger.error("哔哩哔哩视频解析失败: " + e.getMessage(), e);
			throw e;
		} finally {
			// 确保处理历史记录被更新
			processHistoryService.saveProcess(saveProcess.getId(), video, platform);
		}
	}

	/**
	 * 抖音解析
	 * 
	 * @param platform
	 * @param video
	 * @throws Exception
	 */
	public void dyvideo(String platform, String video) throws Exception {
		dyvideo(platform, video, null);
	}

	public void dyvideo(String platform, String video, Integer historyId) throws Exception {
		boolean dtkMode = douyinDataProviderService != null && douyinDataProviderService.isDtkOnly();
		boolean autoMode = douyinDataProviderService != null && douyinDataProviderService.isAuto();
		String cookie = dtkMode ? "" : platformCookieService.currentDouyinCookie("single_video");
		if (dtkMode || autoMode || (null != cookie && !cookie.equals(""))) {
			Map<String, String> downVideo = dtkMode || autoMode
					? douyinDataProviderService.fetchDirect(video, cookie)
					: DouUtil.downVideoWithoutHybridSupplement(video, historyId, cookie);
			if(downVideo!= null) {
				if (!dtkMode && !autoMode) platformCookieService.reportSuccess("抖音", cookie);
				this.putRecord(downVideo.get("awemeid"), downVideo.get("desc"), downVideo.get("videoplay"),
						downVideo.get("cover"), platform, video, downVideo.get("type"), cookie, downVideo);
				System.gc();
				sendNotify.sendNotifyData(downVideo.get("desc"), video, platform);
				if (historyId == null) {
					ProcessHistoryEntity saveProcess = processHistoryService.saveProcess(null, video, platform);
					processHistoryService.completeProcess(saveProcess.getId(), "任务执行完成");
				}
			}
			if (downVideo == null) {
				if (!dtkMode && !autoMode) platformCookieService.reportRisk("抖音", cookie, "single video parse failed");
				throw new IOException("Douyin single video parser returned no media");
			}
		} else {
			throw new IllegalStateException("Douyin cookie is not configured");
		}

	}

	/**
	 * 推送建档
	 * 
	 * @param awemeId
	 * @param desc
	 * @param playApi
	 * @param cover
	 * @param platform
	 * @throws IOException
	 * @throws InterruptedException 
	 */
	public void putRecord(String awemeId, String desc, String playApi, String cover, String platform,
			String originaladdress, String type, String cookie, Map<String, String> map) throws IOException, InterruptedException {
		if (blockedWorkService.isBlocked(platform, awemeId, "video")) {
			logger.info("[DirectData] blocked work hit platform={} workId={}, skip save", platform, awemeId);
			return;
		}
		String nickname = map.get("nickname");
		String create_time = map.get("create_time");
		String filename = FileNameTemplateUtil.resolveFileName(desc, awemeId, nickname, create_time, "抖音");
		String videofile = FileUtil.generateDir(Global.down_path, Global.platform.douyin.name(), true, filename, null,
				null);
		String videounrealaddr = FileUtil.generateDir(false, Global.platform.douyin.name(), true, filename, null,
				"mp4");
		String coverunaddr = FileUtil.generateDir(false, Global.platform.douyin.name(), true, filename, null, "jpg");
		String coverfile = filename + ".jpg";
		logger.info("已使用f2库进行解析,下载器类型为:" + Global.downtype);
		if (Global.downtype.equals("a2")) {
			Aria2Util.sendMessage(Global.a2_link,
					Aria2Util.createDouparameter(playApi,
							FileUtil.generateDir(Global.down_path, Global.platform.douyin.name(), true, filename, null,null),
							filename + ".mp4", Global.a2_token, cookie));
		}
		HashMap<String, String> header = new HashMap<String, String>();
		header.put("Referer", "https://www.douyin.com/");
		header.put("User-Agent", DouUtil.ua);
		header.put("cookie", cookie);
		if (Global.downtype.equals("http")) {
			// 内置下载器
			videofile = FileUtil.generateDir(true, Global.platform.douyin.name(), true, filename, null, null);
			if (Global.RangeNumber == 1) {
				HttpUtil.downloadFileWithOkHttp(playApi, filename + ".mp4", videofile, header);
			} else {
				HttpUtil.downloadFileWithOkHttp(playApi, filename + ".mp4", videofile, header, Global.RangeNumber);
			}
		}

		String coverdir = FileUtil.generateDir(true, Global.platform.douyin.name(), true, filename, null, null);
		String coverAddress = downloadDouyinCover(cover, coverfile, coverdir, coverunaddr, header);
		VideoDataEntity videoDataEntity = new VideoDataEntity(awemeId, desc, desc, platform, coverAddress, videofile+filename + ".mp4",
				videounrealaddr, originaladdress);
		String secUid = map.get("sec_uid");
		String uniqueId = map.get("unique_id");
		String uid = map.get("uid");
		String authorUidForSave = AuthorProfileService.preferDouyinAuthorUid(secUid, uid);
		rawPayloadService.storeVideoRawPayload(videoDataEntity,
				map.get("jsonData") != null ? map.get("jsonData") : JSONObject.toJSONString(map));
		videoDataEntity.setPublishtime(formatPublishTimeFromEpochSeconds(create_time));
		videoDataEntity.setSourceurl(DouyinSourceUrlUtil.video(awemeId));
		authorProfileService.upsertAuthor("抖音", authorUidForSave, uniqueId, nickname, map.get("avatar_thumb"),
				AuthorIdentityUtil.douyinHomepage(authorUidForSave));
		videoDataEntity.setAuthoruid(authorUidForSave);
		videoDataEntity.setSecuid(authorUidForSave);
		videoDataEntity.setAuthorusername(uniqueId);
		videoDataEntity.setUniqueid(uniqueId);
		videoDataEntity.setAuthoravatar(map.get("avatar_thumb"));
		// 生成元数据
		if (Global.getGeneratenfo) {
			// 下载发布者头像
			String publisher = nickname + "-" + authorUidForSave + ".png";
			HttpUtil.downloadFileWithOkHttp(map.get("avatar_thumb"), publisher, coverdir, header);
			if (null != Global.nfonetaddr && !"".equals(Global.nfonetaddr)) {
				String publisherdir = FileUtil.generateDir(false, Global.platform.douyin.name(), true, filename, null,
						null);
				// System.out.println(publisherdir);
				publisher = Global.nfonetaddr + publisherdir + "/" + publisher + "?apptoken=" + Global.readonlytoken;
			}
			EmbyMetadataGenerator.createDouNfo(nickname, authorUidForSave, publisher, create_time, awemeId,
					desc, desc, coverfile, videofile);
			videoDataEntity.setVideoauthor(nickname);
		} else {
			videoDataEntity.setVideoauthor(nickname);
		}
		// 推送完成后建立历史资料 此处注意 a2 地址需要与spring boot 一致否则 无法打开视频
		videofile = videofile + filename + ".mp4";


		authorProfileService.prepareVideoAuthorForSave(videoDataEntity);
		videoDataDao.save(videoDataEntity);
		logger.info("下载流程结束");
	}

	String downloadDouyinCover(String cover, String coverfile, String coverdir, String coverunaddr,
			Map<String, String> header) {
		if (!isHttpUrl(cover)) {
			return null;
		}
		try {
			String result = HttpUtil.downloadFileWithOkHttp(cover, coverfile, coverdir, header);
			if ("0".equals(result)) {
				return coverunaddr;
			}
			logger.warn("抖音封面下载失败，使用远程封面地址: {}", cover);
		} catch (Exception e) {
			logger.warn("抖音封面下载异常，使用远程封面地址: {}", cover, e);
		}
		return cover;
	}

	private boolean isHttpUrl(String value) {
		if (StringUtils.isBlank(value)) {
			return false;
		}
		try {
			URI uri = URI.create(value.trim());
			String scheme = uri.getScheme();
			return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
					&& StringUtils.isNotBlank(uri.getHost());
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	private String firstNotBlank(String first, String second) {
		if (first != null && !first.trim().isEmpty()) {
			return first;
		}
		return second;
	}

	private String formatPublishTimeFromEpochSeconds(String epochSeconds) {
		return DateUtils.normalizePublishTime(epochSeconds);
	}

	/**
	 * 判断是否为json
	 * 
	 * @param str
	 * @return
	 */
	@SuppressWarnings("unused")
	public static boolean isJSONString(String str) {
		boolean result = false;
		try {
			JSONObject obj = JSONObject.parseObject(str);
			result = true;
		} catch (Exception e) {
			result = false;
		}
		return result;
	}

	/**
	 * 获得文本中的https地址
	 * 
	 * @param videourl
	 * @return
	 */
	public String findAddr(String videourl) {
		return this.getUrl(videourl);
	}

	/**
	 * 正则获取url
	 * 
	 * @param input
	 * @return
	 */
	public String getUrl(String input) {
		String regex = "(https?|ftp|file)://[-A-Za-z0-9+&@#/%?=~_|!:,.;]+[-A-Za-z0-9+&@#/%=~_|]";
		Pattern pattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
		Matcher matcher = pattern.matcher(input);
		if (matcher.find()) {
			return matcher.group();
		}
		return "";
	}

	public String getPlatform(String input) {
		if (input.contains("抖音")) {
			return "抖音";
		}
		if (input.contains("哔哩")) {
			return "哔哩";
		}
		if (input.contains("steamcommunity.com")) {
			return "steam";
		}
		if (input.contains(".kuaishou.com")) {
			return "快手";
		}
		if (input.contains(".weibo.com")) {
			return "微博";
		}
		return URLUtil.urlAnalysis(input);
	}

	public VideoDataEntity findByVideoid(String id, String platform) {
		List<VideoDataEntity> findByVideoid = videoDataDao.findByVideoidAndVideoplatform(id, platform);
		if (findByVideoid.size() > 1) {
			return findByVideoid.get(0);
		}
		return null;
	}

	public static void main(String[] args) {

	}

	public AjaxEntity directData(VideoDataEntity video,HttpServletRequest resq) {
		String type = resq.getParameter("type");
		if("1".equals(type)) {
			if (isYoutubeCollectionInput(video.getOriginaladdress())) {
				return directData(Global.apptoken, video.getOriginaladdress(), "local");
			}
			try {
				SubmissionResult result = submitProcessingVideos(Global.apptoken, video.getOriginaladdress(),
						resq.getParameter("sourceType"), resq.getParameter("title"),
						resq.getParameter("author"), resq.getParameter("batchId"));
				return applySubmission(new AjaxEntity(Global.ajax_success, "提交成功", null), result);
			} catch (Exception e) {
				return new AjaxEntity(Global.ajax_uri_error, "submission failed: " + e.getMessage(), null);
			}
		}else {
			return directData(Global.apptoken, video.getOriginaladdress(),"local");
		}
	}
	
	public AjaxEntity directData(String token, String video,String type) {
		if ("http".equals(type) && !"video_standard".equals(Global.frontend)) {
			return null;
		}
		if (!(Objects.equals(token, Global.apptoken) || Objects.equals(token, Global.readonlytoken))) {
			return new AjaxEntity(Global.ajax_uri_error, "token 错误", null);
		}
		PlatformResolver.Resolution resolution = platformResolver.resolve(video).orElse(null);
		if (resolution != null && platformAdapterProperties.useNewAdapter(resolution.platform().getKey())
				&& !isYoutubeCollectionInput(video)) {
			try {
				return newAdapterPreview(video);
			} catch (RuntimeException e) {
				return handlePlatformError(resolution.platform().getDisplayName(), e);
			}
		}
		return legacyDirectData(token, video, type);
	}

	private boolean isYoutubeCollectionInput(String input) {
		if (input == null || platformResolver == null) return false;
		String normalized = input.toLowerCase(java.util.Locale.ROOT);
		boolean youtube = platformResolver.resolve(input)
				.map(value -> "youtube".equals(value.platform().getKey()))
				.orElse(false);
		if (!youtube) return false;
		return normalized.contains("/playlist?")
				|| Pattern.compile("[?&]list=[^&\\s]+").matcher(normalized).find();
	}

	AjaxEntity legacyDirectData(String token, String video,String type) {
		if ("http".equals(type) && !"video_standard".equals(Global.frontend)) {
		    logger.info("当前主页模式不支持该接口调用");
		    return null;
		}
		String platform = this.getPlatform(video);
		String url = this.getUrl(video);
		try {
			// 1. 验证 token
			if (!(Objects.equals(token, Global.apptoken) || Objects.equals(token, Global.readonlytoken))) {
				return new AjaxEntity(Global.ajax_uri_error, "token 错误", null);
			}
			if (platform == null || url == null || url.isEmpty()) {
				return new AjaxEntity(Global.ajax_uri_error, "无法识别视频链接", null);
			}
			logger.info("解析视频 - 平台: {}, URL: {}", platform, url);
			
			Map<String, Object> result = new HashMap<>();
			
			// 3. 如果是抖音平台，使用 DouUtil
			if (platform.equals("抖音")) {
				boolean dtkMode = douyinDataProviderService != null && douyinDataProviderService.isDtkOnly();
				boolean autoMode = douyinDataProviderService != null && douyinDataProviderService.isAuto();
				String cookie = dtkMode ? "" : platformCookieService.currentDouyinCookie("direct_parse");
				Map<String, String> douData = dtkMode || autoMode
						? douyinDataProviderService.fetchDirect(url, cookie)
						: DouUtil.downVideoWithoutHybridSupplement(url, null, cookie);
				if (douData == null) {
					if (!dtkMode && !autoMode) platformCookieService.reportRisk("抖音", cookie, "direct parse failed");
					return new AjaxEntity(Global.ajax_uri_error, "解析失败", null);
				}
				if (!dtkMode && !autoMode) platformCookieService.reportSuccess("抖音", cookie);
				
				result.put("platform", "抖音");
				result.put("videoUrl", douData.get("videoplay"));
				result.put("coverUrl", douData.get("cover"));
				result.put("title", douData.get("desc"));
				result.put("author", douData.get("nickname"));
				result.put("isDash", false);
				result.put("needReferer", true);
				result.put("referer", "https://www.douyin.com/");
				
			} else if (platform.equals("快手")) {
				// 4. 快手平台使用 KuaishouParser
				String kuaishouCookie = platformCookieService.currentKuaishouCookie("direct_parse");
				
				KuaishouParser.VideoInfo videoInfo = KuaishouParser.parseVideo(url, kuaishouCookie);
				
				result.put("platform", "快手");
				// 优先使用H265链接，如果没有则使用普通视频链接
				String videoUrl = videoInfo.getH265Url();
				if (videoUrl == null || videoUrl.isEmpty()) {
					videoUrl = videoInfo.getVideoUrl();
				}
				// 校验视频地址是否可用
				if (videoUrl == null || videoUrl.isEmpty()) {
					return new AjaxEntity(Global.ajax_uri_error, "视频地址不可用", null);
				}
				result.put("videoUrl", videoUrl);
				result.put("coverUrl", videoInfo.getCoverUrl());
				result.put("title", videoInfo.getTitle());
				result.put("author", videoInfo.getAuthor());
				result.put("duration", videoInfo.getDuration());
				result.put("isDash", false);
				result.put("needReferer", true);
				result.put("referer", "https://www.kuaishou.com/");
			} else if (platform.equals("小红书")) {
				XiaohongshuParser.VideoInfo videoInfo = XiaohongshuParser.parseVideo(url);
				if (videoInfo == null) {
					return new AjaxEntity(Global.ajax_uri_error, "小红书解析失败，请检查链接是否正确", null);
				}
				
				result.put("platform", "小红书");
				result.put("title", videoInfo.getTitle());
				result.put("author", videoInfo.getAuthor());
				result.put("coverUrl", videoInfo.getCoverUrl());
				if ("video".equals(videoInfo.getType()) && videoInfo.getVideoUrl() != null && !videoInfo.getVideoUrl().isEmpty()) {
					result.put("videoUrl", videoInfo.getVideoUrl());
					result.put("duration", videoInfo.getDuration());
					result.put("isDash", false);
					result.put("needReferer", true);
					result.put("referer", "https://www.xiaohongshu.com/");
					result.put("mediaType", "video");
				} else {
					// 图文类型，返回图片列表供用户选择
					if (videoInfo.getImageUrls() != null && !videoInfo.getImageUrls().isEmpty()) {
						result.put("videoUrl", videoInfo.getImageUrls().get(0)); // 使用第一张图片作为默认
						result.put("imageUrls", videoInfo.getImageUrls());
						result.put("mediaType", "image");
						result.put("isDash", false);
						result.put("needReferer", true);
						result.put("referer", "https://www.xiaohongshu.com/");
					} else {
						return new AjaxEntity(Global.ajax_uri_error, "未找到可下载的内容", null);
					}
				}
				
			} else if (platform.equals("网易云音乐") || platform.equals("QQ音乐")) {
				try {
					String jsonStr = YtDlpUtil.execForAudioJson(url, platform);
					
					JSONObject jsonObject;
					try {
						jsonObject = JSONObject.parseObject(jsonStr.trim());
						if (jsonObject == null) {
							return new AjaxEntity(Global.ajax_uri_error, "音乐解析失败: JSON数据为空", null);
						}
					} catch (Exception e) {
						logger.error("音乐JSON解析失败，原始数据: {}", jsonStr);
						return handlePlatformError(platform, e);
					}
					
					result.put("platform", platform);
					result.put("title", jsonObject.getString("title"));
					result.put("author", jsonObject.getString("uploader"));
					result.put("duration", jsonObject.getInteger("duration"));
					result.put("mediaType", "audio");
					result.put("coverUrl", extractBestCoverUrl(jsonObject));
					
					String audioUrl = jsonObject.getString("url");
					if (audioUrl == null || audioUrl.isEmpty()) {
						JSONArray formats = jsonObject.getJSONArray("formats");
						audioUrl = extractBestAudioUrl(formats);
					}
					
					if (audioUrl == null || audioUrl.isEmpty()) {
						return new AjaxEntity(Global.ajax_uri_error, "无法获取音频下载地址", null);
					}
					
					result.put("videoUrl", audioUrl);
					result.put("isDash", false);
					result.put("needReferer", false);
					
				} catch (Exception e) {
					return handlePlatformError(platform, e);
				}
				
			} else {
				// 7. 其他平台使用 yt-dlp
				String jsonStr = YtDlpUtil.execForJson(url, platform);
				// 使用正则表达式处理不同操作系统的换行符
				String[] jsonLines = jsonStr.trim().split("\\r?\\n");
				List<JSONObject> allVideos = new ArrayList<>();
				// 解析所有有效的 JSON 对象
				for (String line : jsonLines) {
					line = line.trim();
					if (!line.isEmpty()) {
						try {
							JSONObject obj = JSONObject.parseObject(line);
							if (obj != null) {
								allVideos.add(obj);
							}
						} catch (Exception e) {
							logger.warn("跳过无效的 JSON 行: {}, 错误: {}", line.substring(0, Math.min(line.length(), 100)), e.getMessage());
						}
					}
				}
				if (allVideos.isEmpty()) {
					logger.error("JSON解析失败，原始数据: {}", jsonStr);
					return new AjaxEntity(Global.ajax_uri_error, "视频解析失败: 未找到有效的视频数据", null);
				}
				if (allVideos.size() == 1) {
					JSONArray entries = allVideos.get(0).getJSONArray("entries");
					if (entries != null && !entries.isEmpty()) {
						List<JSONObject> expanded = new ArrayList<>();
						for (int i = 0; i < entries.size(); i++) {
							JSONObject entry = entries.getJSONObject(i);
							if (entry != null) expanded.add(entry);
						}
						if (!expanded.isEmpty()) allVideos = expanded;
					}
				}
				// 如果有多个视频，返回视频列表
				if (allVideos.size() > 1 || isYoutubeCollectionInput(video)) {
					logger.info("检测到 {} 个视频，全部返回", allVideos.size());
					List<Map<String, Object>> videoList = new ArrayList<>();
					for (int i = 0; i < allVideos.size(); i++) {
						JSONObject jsonObject = allVideos.get(i);
						Map<String, Object> videoItem = new HashMap<>();
						videoItem.put("index", i + 1);
						videoItem.put("title", jsonObject.getString("title"));
						videoItem.put("platform", platform);
						videoItem.put("workId", firstText(jsonObject.getString("id"), jsonObject.getString("display_id")));
						videoItem.put("author", jsonObject.getString("uploader"));
						videoItem.put("duration", jsonObject.getInteger("duration"));
						videoItem.put("publishTime", normalizeLegacyPublishTime(jsonObject));
						videoItem.put("coverUrl", extractBestCoverUrlSimple(jsonObject));
						// A playlist item must be submitted again as its canonical work URL.
						// The media URL (when present) is often short-lived and cannot be
						// handed to the normal ingest pipeline.
						String sourceUrl = jsonObject.getString("webpage_url");
						if (sourceUrl == null || sourceUrl.isEmpty()) {
							sourceUrl = jsonObject.getString("original_url");
						}
						if (sourceUrl == null || sourceUrl.isEmpty()) {
							String workId = firstText(jsonObject.getString("id"), jsonObject.getString("display_id"));
							if (isYoutubeCollectionInput(video) && workId != null) {
								sourceUrl = "https://www.youtube.com/watch?v=" + workId;
							} else {
								sourceUrl = jsonObject.getString("url");
							}
						}
						videoItem.put("sourceUrl", sourceUrl);
						
						JSONArray formats = jsonObject.getJSONArray("formats");
						VideoUrlResult urlResult = selectBestVideoUrl(formats);
						String videoUrl = urlResult.videoUrl;
						if (videoUrl == null) {
							videoUrl = jsonObject.getString("url");
						}
						String itemType = jsonObject.getString("_type");
						if (("url".equalsIgnoreCase(itemType) || "url_transparent".equalsIgnoreCase(itemType))
								&& Objects.equals(videoUrl, sourceUrl)) {
							videoUrl = null;
						}
						
						videoItem.put("videoUrl", videoUrl);
						videoItem.put("audioUrl", urlResult.audioUrl);
						videoItem.put("isDash", urlResult.isDash);
						
						videoList.add(videoItem);
					}
					
					Map<String, Object> multiResult = new HashMap<>();
					multiResult.put("type", "multiple");
					multiResult.put("platform", platform);
					multiResult.put("totalCount", allVideos.size());
					multiResult.put("videos", videoList);
					
					return new AjaxEntity(Global.ajax_success, "成功解析 " + allVideos.size() + " 个视频", multiResult);
				}
				
				// 单个视频的处理
				JSONObject jsonObject = allVideos.get(0);
				
				result.put("platform", platform);
				result.put("title", jsonObject.getString("title"));
				result.put("author", jsonObject.getString("uploader"));
				result.put("duration", jsonObject.getInteger("duration"));
				result.put("coverUrl", extractBestCoverUrlSimple(jsonObject));
				
				String entryType = jsonObject.getString("_type");
				if ("playlist".equals(entryType)) {
					return new AjaxEntity(Global.ajax_uri_error, "检测到播放列表，不支持播放列表模式。", null);
				}
				
				JSONArray formats = jsonObject.getJSONArray("formats");
				VideoUrlResult urlResult = selectBestVideoUrl(formats);
				String videoUrl = urlResult.videoUrl;
				
				if (videoUrl == null) {
					videoUrl = jsonObject.getString("url");
					if (videoUrl != null) {
						logger.info("使用顶层 URL 字段");
					}
				}
				
				if (videoUrl == null || videoUrl.isEmpty()) {
					logger.error("无法从JSON中提取视频URL，JSON keys: {}", jsonObject.keySet());
					return new AjaxEntity(Global.ajax_uri_error, "解析失败: 无法获取视频下载地址", null);
				}
				result.put("audioUrl", urlResult.audioUrl);
				result.put("videoUrl", videoUrl);
				result.put("isDash", urlResult.isDash);
				result.put("needReferer", false);
			}
			
			return new AjaxEntity(Global.ajax_success, "解析成功", result);
			
		} catch (Exception e) {
			return handlePlatformError(platform, e);
		}
	}

	private AjaxEntity newAdapterPreview(String input) {
		WorkMetadata metadata = workIngestService.preview(input);
		Map<String, Object> result = new HashMap<>();
		result.put("platform", metadata.getPlatformDisplayName());
		result.put("platformKey", metadata.getPlatformKey());
		result.put("workId", metadata.getWorkId());
		result.put("contentType", metadata.getContentType().getValue());
		result.put("supportTier", metadata.getSupportTier() == null ? null
				: metadata.getSupportTier().name().toLowerCase());
		result.put("sourceUrl", metadata.getSourceUrl());
		result.put("originalAddress", metadata.getOriginalAddress());
		result.put("title", metadata.getTitle());
		result.put("description", metadata.getDescription());
		result.put("author", metadata.getAuthorName());
		result.put("authorId", metadata.getAuthorId());
		result.put("authorUsername", metadata.getAuthorUsername());
		result.put("authorAvatar", metadata.getAuthorAvatar());
		result.put("authorHomepage", metadata.getAuthorHomepage());
		result.put("authorSignature", metadata.getAuthorSignature());
		result.put("publishTime", metadata.getPublishTime());
		result.put("coverUrl", metadata.getCoverUrl());
		List<Map<String, Object>> resources = new ArrayList<>();
		List<String> visualUrls = new ArrayList<>();
		String firstVideo = null;
		String firstAudio = null;
		String referer = null;
		for (WorkMediaResource resource : metadata.getMediaResources()) {
			Map<String, Object> item = new HashMap<>();
			item.put("order", resource.getOrder());
			item.put("type", resource.getType().name().toLowerCase());
			item.put("url", resource.getSourceUrl());
			item.put("extension", resource.getExpectedExtension());
			resources.add(item);
			if (resource.getType() != WorkMediaResource.Type.AUDIO && resource.getSourceUrl() != null) {
				visualUrls.add(resource.getSourceUrl());
			}
			if (firstVideo == null && resource.getType() == WorkMediaResource.Type.VIDEO) {
				firstVideo = resource.getSourceUrl();
			}
			if (firstAudio == null && resource.getType() == WorkMediaResource.Type.AUDIO) {
				firstAudio = resource.getSourceUrl();
			}
			if (referer == null) referer = firstHeader(resource.getRequestHeaders(), "Referer");
		}
		result.put("mediaResources", resources);
		result.put("videoUrl", firstVideo == null && !visualUrls.isEmpty() ? visualUrls.get(0) : firstVideo);
		result.put("audioUrl", firstAudio);
		result.put("imageUrls", metadata.getContentType() == WorkContentType.VIDEO ? null : visualUrls);
		result.put("mediaType", metadata.getContentType() == WorkContentType.VIDEO ? "video"
				: metadata.getContentType() == WorkContentType.GRAPHIC ? "image" : "mixed");
		result.put("isDash", firstAudio != null);
		result.put("needReferer", referer != null);
		result.put("referer", referer);
		AjaxEntity response = new AjaxEntity(Global.ajax_success, "parsed", result);
		response.setPlatformKey(metadata.getPlatformKey());
		response.setMode("new");
		response.setStatus("preview");
		return response;
	}

	private String firstHeader(Map<String, String> headers, String key) {
		if (headers == null) return null;
		for (Map.Entry<String, String> entry : headers.entrySet()) {
			if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key)) return entry.getValue();
		}
		return null;
	}

	private String normalizeLegacyPublishTime(JSONObject object) {
		if (object == null) return null;
		String raw = firstText(object.getString("timestamp"), object.getString("release_timestamp"),
				object.getString("upload_date"), object.getString("date"));
		return DateUtils.normalizePublishTime(raw);
	}

	private String safeYear(String publishTime) {
		return publishTime != null && publishTime.length() >= 4 ? publishTime.substring(0, 4) : null;
	}

	private String firstText(String... values) {
		if (values == null) return null;
		for (String value : values) {
			if (value != null && !value.trim().isEmpty()) return value.trim();
		}
		return null;
	}

	public AjaxEntity applySubmission(AjaxEntity response, SubmissionResult result) {
		if (response == null || result == null) return response;
		response.setTaskId(result.taskId());
		response.setPlatformKey(result.platformKey());
		response.setMode(result.mode());
		response.setStatus(result.status());
		return response;
	}

	private String extractBestCoverUrl(JSONObject jsonObject) {
		String coverUrl = jsonObject.getString("thumbnail");
		if (coverUrl == null || coverUrl.isEmpty()) {
			JSONArray thumbnails = jsonObject.getJSONArray("thumbnails");
			if (thumbnails != null && thumbnails.size() > 0) {
				JSONObject bestThumb = null;
				int maxResolution = 0;
				for (int i = 0; i < thumbnails.size(); i++) {
					JSONObject thumb = thumbnails.getJSONObject(i);
					Integer width = thumb.getInteger("width");
					Integer height = thumb.getInteger("height");
					int resolution = (width != null ? width : 0) * (height != null ? height : 0);
					if (resolution > maxResolution || bestThumb == null) {
						maxResolution = resolution;
						bestThumb = thumb;
					}
				}
				if (bestThumb != null) {
					coverUrl = bestThumb.getString("url");
				}
			}
		}
		return coverUrl;
	}

	private String extractBestCoverUrlSimple(JSONObject jsonObject) {
		String coverUrl = jsonObject.getString("thumbnail");
		if (coverUrl == null || coverUrl.isEmpty()) {
			JSONArray thumbnails = jsonObject.getJSONArray("thumbnails");
			if (thumbnails != null && thumbnails.size() > 0) {
				JSONObject lastThumb = thumbnails.getJSONObject(thumbnails.size() - 1);
				coverUrl = lastThumb.getString("url");
			}
		}
		return coverUrl;
	}

	private static class VideoUrlResult {
		String videoUrl;
		String audioUrl;
		boolean isDash;
		int height;

		VideoUrlResult(String videoUrl, boolean isDash, int height) {
			this.videoUrl = videoUrl;
			this.isDash = isDash;
			this.height = height;
		}
		VideoUrlResult(String videoUrl,String audioUrl, boolean isDash, int height) {
			this.videoUrl = videoUrl;
			this.audioUrl =audioUrl;
			this.isDash = isDash;
			this.height = height;
		}
	}

	private VideoUrlResult selectBestVideoUrl(JSONArray formats) {
		if (formats == null || formats.size() == 0) {
			return new VideoUrlResult(null, false, 0);
		}

		JSONObject bestMergedFormat = null;
		JSONObject bestVideoFormat = null;
		JSONObject bestAudioFormat = null;
		int bestMergedHeight = 0;
		int bestVideoHeight = 0;
		boolean hasAudioOnly = false;
		double bestMergedBitrate = -1.0;
		double bestVideoBitrate = -1.0;
		double bestAudioBitrate = -1.0;
		for (int i = 0; i < formats.size(); i++) {
		    JSONObject format = formats.getJSONObject(i);
		    String vcodec = format.getString("vcodec");
		    String acodec = format.getString("acodec");
		    String vExt = format.getString("video_ext");
		    String aExt = format.getString("audio_ext");
		    String protocol = format.getString("protocol");
		    String formatUrl = format.getString("url");
		    if (formatUrl == null || formatUrl.isEmpty()) continue;
		    boolean hasVideo = (vcodec != null && !"none".equals(vcodec)) || (vExt != null && !"none".equals(vExt));
		    boolean hasAudio = (acodec != null && !"none".equals(acodec)) || (aExt != null && !"none".equals(aExt));
		    int height = format.getInteger("height") != null ? format.getInteger("height") : 0;
		    double tbr = 0.0;
		    if (format.get("tbr") != null) {
		        tbr = format.getDoubleValue("tbr");
		    }
		    if (hasVideo && !hasAudio) {
		        if (height > bestVideoHeight) {
		            bestVideoFormat = format;
		            bestVideoHeight = height;
		            bestVideoBitrate = tbr;
		        } else if (height == bestVideoHeight && height > 0) {
		            String currentBestProto = bestVideoFormat.getString("protocol");
		            boolean isNewDirect = "https".equals(protocol) || "http".equals(protocol);
		            boolean isCurrentDirect = "https".equals(currentBestProto) || "http".equals(currentBestProto);
		            if (isNewDirect && !isCurrentDirect) {
		                bestVideoFormat = format;
		                bestVideoBitrate = tbr;
		            } else if (isNewDirect == isCurrentDirect && tbr > bestVideoBitrate) {
		                bestVideoFormat = format;
		                bestVideoBitrate = tbr;
		            }
		            if(isNewDirect) {
		            	hasAudioOnly = false;
		            }
		        }
		    } 
		    else if (!hasVideo && hasAudio) {
		    	hasAudioOnly = true;
		        if (tbr > bestAudioBitrate) {
		            bestAudioFormat = format;
		            bestAudioBitrate = tbr;
		        }
		    } 
		    else if (hasVideo && hasAudio) {
		        if (height > bestMergedHeight) {
		            bestMergedFormat = format;
		            bestMergedHeight = height;
		            bestMergedBitrate = tbr;
		        } else if (height == bestMergedHeight && tbr > bestMergedBitrate) {
		            bestMergedBitrate = tbr;
		            bestMergedFormat = format;
		        }
		    }
		}
		if (bestMergedFormat != null) {
			logger.info("使用合并格式: 分辨率 {}p", bestMergedHeight);
			return new VideoUrlResult(bestMergedFormat.getString("url"), false, bestMergedHeight);
		}

		boolean isDash = bestVideoFormat != null && hasAudioOnly;
		if (bestVideoFormat != null) {
			logger.info("使用视频流: 分辨率 {}p, DASH模式: {}", bestVideoHeight, isDash);
			if(bestAudioFormat!=null) {
				return new VideoUrlResult(bestVideoFormat.getString("url"),bestAudioFormat.getString("url"),isDash, bestVideoHeight);
			}else {
				return new VideoUrlResult(bestVideoFormat.getString("url"),isDash, bestVideoHeight);
			}
		
		
		}

		return new VideoUrlResult(null, false, 0);
	}

	private String extractBestAudioUrl(JSONArray formats) {
		if (formats == null || formats.size() == 0) {
			return null;
		}

		JSONObject bestFormat = null;
		int maxBitrate = 0;

		for (int i = 0; i < formats.size(); i++) {
			JSONObject format = formats.getJSONObject(i);
			String formatUrl = format.getString("url");
			if (formatUrl == null || formatUrl.isEmpty()) continue;

			Integer abr = format.getInteger("abr");
			Integer tbr = format.getInteger("tbr");
			int bitrate = (abr != null ? abr : 0) + (tbr != null ? tbr : 0);

			if (bitrate > maxBitrate || bestFormat == null) {
				maxBitrate = bitrate;
				bestFormat = format;
			}
		}

		return bestFormat != null ? bestFormat.getString("url") : null;
	}

	private AjaxEntity handlePlatformError(String platform, Exception e) {
		logger.error("{}平台解析失败", platform, e);
		return new AjaxEntity(Global.ajax_uri_error, platform + "解析失败: " + e.getMessage(), null);
	}

}
