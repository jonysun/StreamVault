package com.flower.spirit.service;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.flower.spirit.common.AjaxEntity;
import com.flower.spirit.config.AppConfig;
import com.flower.spirit.config.Global;
import com.flower.spirit.dao.ConfigDao;
import com.flower.spirit.entity.ConfigEntity;
import com.flower.spirit.entity.CookiesConfigEntity;
import com.flower.spirit.entity.TikTokConfigEntity;
import com.flower.spirit.entity.VideoDataEntity;
import com.flower.spirit.utils.AESUtils;
import com.flower.spirit.utils.BeanUtil;
import com.flower.spirit.utils.MD5Util;
import com.flower.spirit.utils.StringUtil;
import com.flower.spirit.utils.YtDlpUtil;
import com.flower.spirit.utils.sendNotify;


@Service
public class ConfigService {
	
	@Autowired
	private ConfigDao  configDao;
	
	private Logger logger = LoggerFactory.getLogger(ConfigService.class);
	
	@Autowired
	private CookiesConfigService cookiesConfigService;
	
	@Autowired
	private TikTokConfigService tikTokConfigService;
	
	private static String cookiecloud ="";

	public ConfigEntity getData() {
		List<ConfigEntity> list =  configDao.findAll();
		boolean create = list.isEmpty();
		ConfigEntity cfg = create ? new ConfigEntity() : list.get(0);
		if (cfg.getF2logfullonerror() == null || cfg.getF2logfullonerror().trim().isEmpty()) {
			cfg.setF2logfullonerror("1");
		}
		if (cfg.getF2logmasksensitive() == null || cfg.getF2logmasksensitive().trim().isEmpty()) {
			cfg.setF2logmasksensitive("1");
		}
		if (cfg.getF2logmaxpreview() == null || cfg.getF2logmaxpreview().trim().isEmpty()) {
			cfg.setF2logmaxpreview("1000");
		}
		if (cfg.getMediapreviewlimit() == null || cfg.getMediapreviewlimit().trim().isEmpty()) {
			cfg.setMediapreviewlimit("6");
		}
		if (cfg.getCollecttaskintervalms() == null || cfg.getCollecttaskintervalms().trim().isEmpty()) {
			cfg.setCollecttaskintervalms("3000");
		}
		if (cfg.getCollectitemintervalms() == null || cfg.getCollectitemintervalms().trim().isEmpty()) {
			cfg.setCollectitemintervalms("2500");
		}
		if (cfg.getDouyinapiurls() == null) {
			cfg.setDouyinapiurls("");
		}
		if (cfg.getDouyinProvider() == null || cfg.getDouyinProvider().trim().isEmpty()) {
			cfg.setDouyinProvider("F2");
		}
		if (cfg.getDtkBaseUrl() == null) cfg.setDtkBaseUrl("");
		if (cfg.getDtkApiKey() == null) cfg.setDtkApiKey("");
		if (cfg.getDtkTimeoutMs() == null || cfg.getDtkTimeoutMs().trim().isEmpty()) cfg.setDtkTimeoutMs("15000");
		if (cfg.getDtkDetailRefreshEnabled() == null || cfg.getDtkDetailRefreshEnabled().trim().isEmpty()) cfg.setDtkDetailRefreshEnabled("1");
		if (cfg.getDtkAdminBaseUrl() == null) cfg.setDtkAdminBaseUrl("");
		if (cfg.getDtkAdminApiKey() == null) cfg.setDtkAdminApiKey("");
		if (cfg.getDtkAdminWatchlistSyncEnabled() == null || cfg.getDtkAdminWatchlistSyncEnabled().trim().isEmpty()) cfg.setDtkAdminWatchlistSyncEnabled("0");
		if (cfg.getVideolistsortfield() == null || cfg.getVideolistsortfield().trim().isEmpty()) {
			cfg.setVideolistsortfield("id");
		}
		if (cfg.getVideolistsortorder() == null || cfg.getVideolistsortorder().trim().isEmpty()) {
			cfg.setVideolistsortorder("desc");
		}
		if (cfg.getGraphiclistsortfield() == null || cfg.getGraphiclistsortfield().trim().isEmpty()) {
			cfg.setGraphiclistsortfield("id");
		}
		if (cfg.getGraphiclistsortorder() == null || cfg.getGraphiclistsortorder().trim().isEmpty()) {
			cfg.setGraphiclistsortorder("desc");
		}
		if (cfg.getMediahomemode() == null || cfg.getMediahomemode().trim().isEmpty()) {
			cfg.setMediahomemode("grid");
		}
		if (cfg.getMediafeedmuted() == null || cfg.getMediafeedmuted().trim().isEmpty()) {
			cfg.setMediafeedmuted("1");
		}
		if (cfg.getMediafeedsource() == null || cfg.getMediafeedsource().trim().isEmpty()) {
			cfg.setMediafeedsource("prefer_hls");
		}
		if (cfg.getVideolistsortfield() == null || cfg.getVideolistsortfield().trim().isEmpty()) {
			cfg.setVideolistsortfield("id");
		}
		if (cfg.getVideolistsortorder() == null || cfg.getVideolistsortorder().trim().isEmpty()) {
			cfg.setVideolistsortorder("desc");
		}
		if (cfg.getGraphiclistsortfield() == null || cfg.getGraphiclistsortfield().trim().isEmpty()) {
			cfg.setGraphiclistsortfield("id");
		}
		if (cfg.getGraphiclistsortorder() == null || cfg.getGraphiclistsortorder().trim().isEmpty()) {
			cfg.setGraphiclistsortorder("desc");
		}
		if (cfg.getHlsenable() == null || cfg.getHlsenable().trim().isEmpty()) {
			cfg.setHlsenable("0");
		}
		if (cfg.getHlsmode() == null || cfg.getHlsmode().trim().isEmpty()) {
			cfg.setHlsmode("idle");
		}
		if (cfg.getHlsidlewindow() == null || cfg.getHlsidlewindow().trim().isEmpty()) {
			cfg.setHlsidlewindow("01:00-07:00");
		}
		if (cfg.getHlsconcurrency() == null || cfg.getHlsconcurrency().trim().isEmpty()) {
			cfg.setHlsconcurrency("1");
		}
		if (cfg.getHlsprivacyenabled() == null || cfg.getHlsprivacyenabled().trim().isEmpty()) {
			cfg.setHlsprivacyenabled("1");
		}
		if (cfg.getHlssegmentseconds() == null || cfg.getHlssegmentseconds().trim().isEmpty()) {
			cfg.setHlssegmentseconds("4");
		}
		return create ? configDao.save(cfg) : cfg;
	}

	public AjaxEntity saveConfig(ConfigEntity configEntity) {
		
		List<ConfigEntity> list =  configDao.findAll();
		ConfigEntity configData = list.isEmpty() ? new ConfigEntity() : list.get(0);
		String existingDtkApiKey = configData.getDtkApiKey();
		String existingMcpTokenHash = configData.getMcpTokenHash();
		String existingDouyinApiUrls = configData.getDouyinapiurls();
		BeanUtil.copyPropertiesIgnoreCase(configEntity,configData);
		if (configEntity.getMcpTokenHash() == null) {
			configData.setMcpTokenHash(existingMcpTokenHash);
		}
		if (configEntity.getDtkApiKey() == null || configEntity.getDtkApiKey().trim().isEmpty()) {
			configData.setDtkApiKey(existingDtkApiKey);
		}
		if (configEntity.getDtkBaseUrl() == null) {
			configData.setDtkBaseUrl(list.isEmpty() ? null : list.get(0).getDtkBaseUrl());
		}
		if (configEntity.getDouyinapiurls() == null) {
			configData.setDouyinapiurls(existingDouyinApiUrls);
		}
		if (configEntity.getDtkApiPool() != null) {
			configData.setDtkBaseUrl("");
			configData.setDtkApiKey("");
			configData.setDouyinapiurls("");
		}
		configDao.save(configData);
		if (configEntity.getDtkApiPool() != null) {
			Global.douyinApiUrls = "";
			Global.dtkBaseUrl = "";
			Global.dtkApiKey = "";
			Global.dtkApiPool = configData.getDtkApiPool() == null ? "" : configData.getDtkApiPool().trim();
			String provider = configData.getDouyinProvider();
		Global.douyinProvider = normalizeDouyinProvider(provider);
			try {
				Global.dtkTimeoutMs = Math.max(1000, Integer.parseInt(configData.getDtkTimeoutMs()));
			} catch (RuntimeException ignored) {
				Global.dtkTimeoutMs = 15000;
			}
			Global.dtkDetailRefreshEnabled = !"0".equals(configData.getDtkDetailRefreshEnabled());
		}
		Global.apptoken =configEntity.getApptoken();
		if(configEntity.getGeneratenfo()!= null && configEntity.getGeneratenfo().equals("1")) {
			Global.getGeneratenfo =  true;
		}
		if(configEntity.getDanmudown()!= null && configEntity.getDanmudown().equals("1")) {
			Global.danmudown =  true;
		}
		if (configEntity.getAgenttype() != null && !configEntity.getAgenttype().trim().isEmpty() &&
				configEntity.getAgentaddress() != null && !configEntity.getAgentaddress().trim().isEmpty() &&
						configEntity.getAgentport() != null && !configEntity.getAgentport().trim().isEmpty()) {
			Global.proxyinfo = AppConfig.buildProxyArgument(configEntity);
			logger.info("已启动yt-dlp网络代理,代理地址:"+Global.proxyinfo); 
		}else {
			Global.proxyinfo=null;
		}
		if(null!=configEntity.getUseragent() && !"".equals(configEntity.getUseragent())) {
			Global.useragent = configEntity.getUseragent();
		}else {
			Global.useragent = null;
		}
		if(null!=configEntity.getReadonlytoken() && !"".equals(configEntity.getReadonlytoken())) {
			Global.readonlytoken = configEntity.getReadonlytoken();
		}else {
			Global.readonlytoken = null;
		}
		if(null!=configEntity.getYtdlpmode() && !"".equals(configEntity.getYtdlpmode())) {
			Global.ytdlpmode = configEntity.getYtdlpmode();
		}
//		if(null!=configEntity.getYtdlpargs() && !"".equals(configEntity.getYtdlpargs())) {
//			Global.ytdlpargs = configEntity.getYtdlpargs();
//		}
		if(null!=configEntity.getNfonetaddr() && !"".equals(configEntity.getNfonetaddr())) {
			Global.nfonetaddr = configEntity.getNfonetaddr();
		}
		if(null!=configEntity.getFrontend() && !"".equals(configEntity.getFrontend())) {
			Global.frontend = configEntity.getFrontend();
		}
		if ("feed".equalsIgnoreCase(configEntity.getMediahomemode())) {
			Global.mediaHomeMode = "feed";
		} else {
			Global.mediaHomeMode = "grid";
		}
		Global.mediaFeedMuted = !"0".equals(configEntity.getMediafeedmuted());
		String sourceMode = configEntity.getMediafeedsource();
		if (!"mp4_only".equals(sourceMode) && !"hls_only".equals(sourceMode)
				&& !"prefer_mp4".equals(sourceMode) && !"prefer_hls".equals(sourceMode)) {
			sourceMode = "prefer_hls";
		}
		Global.mediaFeedSource = sourceMode;
		Global.videoListSortField = normalizeVideoListSortField(configEntity.getVideolistsortfield());
		Global.videoListSortOrder = normalizeSortOrder(configEntity.getVideolistsortorder());
		Global.graphicListSortField = normalizeGraphicListSortField(configEntity.getGraphiclistsortfield());
		Global.graphicListSortOrder = normalizeSortOrder(configEntity.getGraphiclistsortorder());
		Global.hlsEnable = "1".equals(configEntity.getHlsenable());
		if ("immediate".equalsIgnoreCase(configEntity.getHlsmode())) {
			Global.hlsMode = "immediate";
		} else {
			Global.hlsMode = "idle";
		}
		if (configEntity.getHlsidlewindow() != null && !configEntity.getHlsidlewindow().trim().isEmpty()) {
			Global.hlsIdleWindow = configEntity.getHlsidlewindow().trim();
		}
		if (configEntity.getHlsconcurrency() != null && !configEntity.getHlsconcurrency().trim().isEmpty()) {
			try {
				Global.hlsConcurrency = Math.max(1, Integer.parseInt(configEntity.getHlsconcurrency().trim()));
			} catch (NumberFormatException e) {
				logger.warn("hlsconcurrency配置非法，保持原值: {}", Global.hlsConcurrency);
			}
		}
		Global.hlsPrivacyEnabled = !"0".equals(configEntity.getHlsprivacyenabled());
		if (configEntity.getHlssegmentseconds() != null && !configEntity.getHlssegmentseconds().trim().isEmpty()) {
			try {
				Global.hlsSegmentSeconds = Math.max(2, Integer.parseInt(configEntity.getHlssegmentseconds().trim()));
			} catch (NumberFormatException e) {
				logger.warn("hlssegmentseconds配置非法，保持原值: {}", Global.hlsSegmentSeconds);
			}
		}
		if(null!=configEntity.getRangenum() && !"".equals(configEntity.getRangenum())) {
			Global.RangeNumber = Integer.valueOf(configEntity.getRangenum());
		}
		// 保存隐藏平台配置
		if(configEntity.getHiddenplatforms() != null) {
			Global.hiddenplatforms = configEntity.getHiddenplatforms();
		} else {
			Global.hiddenplatforms = "";
		}
		// 保存自定义文件命名模板
		if(configEntity.getFilenametemplate() != null) {
			Global.filenametemplate = configEntity.getFilenametemplate();
		} else {
			Global.filenametemplate = "";
		}
		if ("1".equals(configEntity.getF2logfullonerror())) {
			Global.f2logfullonerror = true;
		} else if ("0".equals(configEntity.getF2logfullonerror())) {
			Global.f2logfullonerror = false;
		}
		if ("1".equals(configEntity.getF2logmasksensitive())) {
			Global.f2logmasksensitive = true;
		} else if ("0".equals(configEntity.getF2logmasksensitive())) {
			Global.f2logmasksensitive = false;
		}
		if (configEntity.getF2logmaxpreview() != null && !configEntity.getF2logmaxpreview().trim().isEmpty()) {
			try {
				Global.f2logmaxpreview = Integer.parseInt(configEntity.getF2logmaxpreview().trim());
			} catch (NumberFormatException e) {
				logger.warn("f2logmaxpreview配置非法，保持原值: {}", Global.f2logmaxpreview);
			}
		}
		if (configEntity.getMediapreviewlimit() != null && !configEntity.getMediapreviewlimit().trim().isEmpty()) {
			try {
				Global.mediaPreviewLimit = Integer.parseInt(configEntity.getMediapreviewlimit().trim());
			} catch (NumberFormatException e) {
				logger.warn("mediapreviewlimit配置非法，保持原值: {}", Global.mediaPreviewLimit);
			}
		}
		if (configEntity.getCollecttaskintervalms() != null && !configEntity.getCollecttaskintervalms().trim().isEmpty()) {
			try {
				Global.collectTaskIntervalMs = Math.max(0, Integer.parseInt(configEntity.getCollecttaskintervalms().trim()));
			} catch (NumberFormatException e) {
				logger.warn("collecttaskintervalms配置非法，保持原值: {}", Global.collectTaskIntervalMs);
			}
		}
		if (configEntity.getCollectitemintervalms() != null && !configEntity.getCollectitemintervalms().trim().isEmpty()) {
			try {
				Global.collectItemIntervalMs = Math.max(0, Integer.parseInt(configEntity.getCollectitemintervalms().trim()));
			} catch (NumberFormatException e) {
				logger.warn("collectitemintervalms配置非法，保持原值: {}", Global.collectItemIntervalMs);
			}
		}
		Global.douyinApiUrls = configEntity.getDouyinapiurls() == null ? "" : configEntity.getDouyinapiurls();
		String provider = configData.getDouyinProvider();
			Global.douyinProvider = normalizeDouyinProvider(provider);
		Global.dtkBaseUrl = configData.getDtkBaseUrl() == null ? "" : configData.getDtkBaseUrl().trim();
		Global.dtkApiKey = configData.getDtkApiKey() == null ? "" : configData.getDtkApiKey().trim();
		Global.dtkApiPool = configData.getDtkApiPool() == null ? "" : configData.getDtkApiPool().trim();
		try {
			Global.dtkTimeoutMs = Math.max(1000, Integer.parseInt(configData.getDtkTimeoutMs()));
		} catch (RuntimeException ignored) {
			Global.dtkTimeoutMs = 15000;
		}
		Global.dtkDetailRefreshEnabled = !"0".equals(configData.getDtkDetailRefreshEnabled());
		Global.videoListSortField = normalizeVideoListSortField(configEntity.getVideolistsortfield());
		Global.videoListSortOrder = normalizeSortOrder(configEntity.getVideolistsortorder());
		Global.graphicListSortField = normalizeGraphicListSortField(configEntity.getGraphiclistsortfield());
		Global.graphicListSortOrder = normalizeSortOrder(configEntity.getGraphiclistsortorder());
		return new AjaxEntity(Global.ajax_option_success, "操作成功", configEntity);
	}

	public AjaxEntity saveDouyinDownloadConfig(ConfigEntity incoming) {
		List<ConfigEntity> list = configDao.findAll();
		ConfigEntity configData = list.isEmpty() ? new ConfigEntity() : list.get(0);
		if (incoming.getDouyinapiurls() != null) configData.setDouyinapiurls(incoming.getDouyinapiurls());
		if (incoming.getDouyinProvider() != null) configData.setDouyinProvider(incoming.getDouyinProvider());
		if (incoming.getDtkBaseUrl() != null) configData.setDtkBaseUrl(incoming.getDtkBaseUrl());
		if (incoming.getDtkApiKey() != null && !incoming.getDtkApiKey().trim().isEmpty()) {
			configData.setDtkApiKey(incoming.getDtkApiKey());
		}
		if (incoming.getDtkApiPool() != null) configData.setDtkApiPool(incoming.getDtkApiPool());
		if (incoming.getDtkApiPool() != null) {
			configData.setDtkBaseUrl("");
			configData.setDtkApiKey("");
			configData.setDouyinapiurls("");
		}
		if (incoming.getDtkTimeoutMs() != null) configData.setDtkTimeoutMs(incoming.getDtkTimeoutMs());
		if (incoming.getDtkDetailRefreshEnabled() != null) {
			configData.setDtkDetailRefreshEnabled(incoming.getDtkDetailRefreshEnabled());
		}
		configData = configDao.save(configData);

		Global.douyinApiUrls = configData.getDouyinapiurls() == null ? "" : configData.getDouyinapiurls();
		String provider = configData.getDouyinProvider();
		Global.douyinProvider = normalizeDouyinProvider(provider);
		Global.dtkBaseUrl = configData.getDtkBaseUrl() == null ? "" : configData.getDtkBaseUrl().trim();
		Global.dtkApiKey = configData.getDtkApiKey() == null ? "" : configData.getDtkApiKey().trim();
		Global.dtkApiPool = configData.getDtkApiPool() == null ? "" : configData.getDtkApiPool().trim();
		try {
			Global.dtkTimeoutMs = Math.max(1000, Integer.parseInt(configData.getDtkTimeoutMs()));
		} catch (RuntimeException ignored) {
			Global.dtkTimeoutMs = 15000;
		}
		Global.dtkDetailRefreshEnabled = !"0".equals(configData.getDtkDetailRefreshEnabled());
		return new AjaxEntity(Global.ajax_option_success, "抖音下载配置保存成功", java.util.Map.of(
				"douyinProvider", configData.getDouyinProvider() == null ? "" : configData.getDouyinProvider(),
				"dtkApiPoolConfigured", configData.getDtkApiPool() != null && !configData.getDtkApiPool().trim().isEmpty(),
				"dtkTimeoutMs", configData.getDtkTimeoutMs() == null ? "" : configData.getDtkTimeoutMs()));
	}

	private String normalizeDouyinProvider(String provider) {
		if (provider == null) return "F2";
		String value = provider.trim().toUpperCase(java.util.Locale.ROOT);
		return java.util.List.of("F2", "DTK", "AUTO", "RAND", "RANDOM", "ROUND", "ROUND_ROBIN").contains(value) ? value : "F2";
	}

	public AjaxEntity saveDtkAdminConfig(ConfigEntity incoming) {
		List<ConfigEntity> list = configDao.findAll();
		ConfigEntity configData = list.isEmpty() ? new ConfigEntity() : list.get(0);
		if (incoming != null && incoming.getDtkAdminBaseUrl() != null) {
			configData.setDtkAdminBaseUrl(incoming.getDtkAdminBaseUrl().trim());
		}
		if (incoming != null && incoming.getDtkAdminApiKey() != null && !incoming.getDtkAdminApiKey().trim().isEmpty()) {
			configData.setDtkAdminApiKey(incoming.getDtkAdminApiKey().trim());
		}
		if (incoming != null && incoming.getDtkAdminWatchlistSyncEnabled() != null) {
			configData.setDtkAdminWatchlistSyncEnabled("1".equals(incoming.getDtkAdminWatchlistSyncEnabled()) ? "1" : "0");
		}
		configDao.save(configData);
		return new AjaxEntity(Global.ajax_option_success, "DTK 管理配置保存成功", java.util.Map.of(
				"baseUrl", configData.getDtkAdminBaseUrl() == null ? "" : configData.getDtkAdminBaseUrl(),
				"apiKeyConfigured", configData.getDtkAdminApiKey() != null && !configData.getDtkAdminApiKey().trim().isEmpty(),
				"watchlistSyncEnabled", "1".equals(configData.getDtkAdminWatchlistSyncEnabled())));
	}

	private String normalizeVideoListSortField(String value) {
		if ("id".equals(value) || "createtime".equals(value) || "publishtime".equals(value) || "videoauthor".equals(value)) {
			return value;
		}
		return "id";
	}

	private String normalizeGraphicListSortField(String value) {
		if ("id".equals(value) || "createtime".equals(value) || "publishtime".equals(value) || "author".equals(value)) {
			return value;
		}
		return "id";
	}

	private String normalizeSortOrder(String value) {
		return "asc".equalsIgnoreCase(value) ? "asc" : "desc";
	}
	public AjaxEntity ytextractor(VideoDataEntity enity) {
		String detectedPlatform = YtDlpUtil.getPlatform(enity.getOriginaladdress());
		if(detectedPlatform!= null) {
			return new AjaxEntity(Global.ajax_success, "请求成功", detectedPlatform);
		}
		return new AjaxEntity(Global.ajax_uri_error, "请求失败,可能网络不支持或者yt-dlp不支持", null);
	}

	public void cookieCloud(String uuid,String encrypted, String crypto,String source) throws Exception {
		String tilte ="cookieCloud 推送状态";
		String content = "";
		CookiesConfigEntity data =null;
		if(cookiecloud.equals("")) {
			data = cookiesConfigService.getData();
			cookiecloud = data.getCookiecloud();
			if(data.getCookiecloud()==null || data.getCookiecloud().equals("")) {
				return;
			}
		}
		String mm =  MD5Util.MD5(cookiecloud+uuid+"streamvalute");

		if(!source.equalsIgnoreCase(mm)) {
			return;
		}
		if(data== null) {
			data = cookiesConfigService.getData();
		}
		String decrypt = AESUtils.decrypt(uuid,encrypted, data.getCookiecloud());
		if(decrypt ==null ||  decrypt.equals("")) {
			return;
		}
		JSONObject object = JSONObject.parseObject(decrypt);
		JSONObject cookie_data = object.getJSONObject("cookie_data");
		JSONArray weibo = cookie_data.getJSONArray("weibo.com");
		JSONArray douyin = cookie_data.getJSONArray("douyin.com");
		JSONArray xiaohongshu = cookie_data.getJSONArray("xiaohongshu.com");
		JSONArray kuaishou = cookie_data.getJSONArray("kuaishou.com");
		String weibo_cookie = StringUtil.cookiesToString(weibo).trim();
		String douyin_cookie = StringUtil.cookiesToString(douyin).trim();
		String xiaohongshu_cookie = StringUtil.cookiesToString(xiaohongshu).trim();
		String kuaishou_cookie = StringUtil.cookiesToString(kuaishou).trim();
		if(weibo_cookie!=null && !weibo_cookie.equals("") && weibo_cookie.length()>10) {
			data.setWeibocookie(weibo_cookie);
			logger.info("收到cookieCloud weibo cookie更新");
			content =content+"weibo:已被更新\n";
		}
		if(xiaohongshu_cookie!=null && !xiaohongshu_cookie.equals("") && xiaohongshu_cookie.length()>10) {
			data.setRednotecookie(xiaohongshu_cookie);
			logger.info("收到cookieCloud xiaohongshu cookie更新");
			content =content+"xiaohongshu:已被更新\n";
		}
		if(kuaishou_cookie!=null && !kuaishou_cookie.equals("") && kuaishou_cookie.length()>10) {
			data.setKuaishouCookie(kuaishou_cookie);
			logger.info("收到cookieCloud kuaishou cookie更新");
			content =content+"kuaishou:已被更新\n";
		}
		cookiesConfigService.updateCookie(data);
		if(douyin_cookie!=null && !douyin_cookie.equals("") && douyin_cookie.length()>10 && douyin_cookie.contains("odin_tt") && douyin_cookie.contains("sessionid_ss") && douyin_cookie.contains("ttwid") && douyin_cookie.contains("passport_csrf_token")) {
			TikTokConfigEntity dyconfig = tikTokConfigService.getData();
			dyconfig.setCookies(douyin_cookie);
			dyconfig.setCookiepool(replaceFirstCookie(dyconfig.getCookiepool(), douyin_cookie));
			tikTokConfigService.updateTikTokConfig(dyconfig);
			logger.info("收到cookieCloud douyin cookie更新");
			content =content+"douyin:已被更新\n";
		}
		content = content == null || content.isEmpty() ? "无更新成功任务" : content;
		sendNotify.sendMessage(tilte, content);
		
	}

	private String replaceFirstCookie(String pool, String cookie) {
		if (cookie == null || cookie.trim().isEmpty()) {
			return pool;
		}
		if (pool == null || pool.trim().isEmpty()) {
			return cookie.trim();
		}
		String[] lines = pool.split("\\r?\\n", -1);
		boolean replaced = false;
		StringBuilder builder = new StringBuilder();
		for (String line : lines) {
			if (!replaced && line != null && !line.trim().isEmpty()) {
				if (builder.length() > 0) builder.append("\n");
				builder.append(cookie.trim());
				replaced = true;
			} else {
				if (builder.length() > 0) builder.append("\n");
				builder.append(line == null ? "" : line);
			}
		}
		return replaced ? builder.toString() : cookie.trim();
	}

}
