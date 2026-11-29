package com.flower.spirit.entity;

import java.io.Serializable;

import jakarta.persistence.Entity;
import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;

/**
 * 基础配置 app 配置
 * @author flower
 *
 */
@Entity
@Table(name = "biz_config")
public class ConfigEntity implements Serializable {

	/**
	 * 
	 */
	private static final long serialVersionUID = 3373882641617252642L;
	
	@Id
	@GeneratedValue(strategy = GenerationType.TABLE,generator="biz_config_seq")
	@TableGenerator(name = "biz_config_seq", allocationSize = 1, table = "seq_common", pkColumnName = "seq_id", valueColumnName = "seq_count")
    private Integer id;
	
	private String apptoken;
	
	private String readonlytoken;

	@Column(name = "mcp_token_hash", length = 64)
	private String mcpTokenHash;
	
	private String ipauth;
	
	private String openprocesshistory;
	
	private String taskcron; //任务定时器
	
	private String generatenfo;
	
	private String danmudown;
	
	private String agenttype; //类型
	
	private String agentaddress;  //地址
	
	private String agentport;  //端口
	
	private String agentaccpass;  //密码
	
	private String useragent;
	
	private String frontend; //video  nav

	private String mediahomemode; // 媒体首页展示模式: grid/feed

	private String mediafeedmuted; // 滑动模式默认静音自动播放: 1/0

	private String mediafeedsource; // 滑动模式播放编码策略: mp4_only/hls_only/prefer_mp4/prefer_hls

	private String videolistsortfield; // 视频列表默认排序字段

	private String videolistsortorder; // 视频列表默认排序方向

	private String graphiclistsortfield; // 图文列表默认排序字段

	private String graphiclistsortorder; // 图文列表默认排序方向

	private String hlsenable; // 是否启用HLS转码: 1/0

	private String hlsmode; // HLS执行模式: immediate/idle

	private String hlsidlewindow; // HLS闲时时段: HH:mm-HH:mm,可多个逗号分隔

	private String hlsconcurrency; // HLS并发

	private String hlsprivacyenabled; // 隐私视频是否允许转码缓存: 1/0

	private String hlssegmentseconds; // HLS分片时长（秒）
	
	private String ytdlpmode;
	
	// private String ytdlpargs;
	
	private String nfonetaddr;
	
	private String rangenum;
	
	private String hiddenplatforms;  // 在视频首页隐藏的平台（逗号分隔）
	
	private String filenametemplate;  // 自定义文件命名模板

	private String f2logfullonerror; // f2失败时输出完整traceback

	private String f2logmasksensitive; // f2日志敏感信息脱敏

	private String f2logmaxpreview; // f2日志预览最大长度

	private String mediapreviewlimit; // 图影集萃“查看更多”阈值

	private String collecttaskintervalms; // 收藏任务之间间隔（毫秒）

	private String collectitemintervalms; // 收藏任务内子项间隔（毫秒）

	private String douyinapiurls; // 抖音解析API URL列表（多行）

	@Column(name = "douyin_provider")
	private String douyinProvider; // F2, DTK, AUTO, RAND or ROUND

	@Column(name = "dtk_base_url")
	private String dtkBaseUrl;

	@Column(name = "dtk_api_key")
	private String dtkApiKey;
	@Column(name = "dtk_api_pool", columnDefinition = "TEXT")
	private String dtkApiPool;

	@Column(name = "dtk_timeout_ms")
	private String dtkTimeoutMs;

	@Column(name = "dtk_detail_refresh_enabled")
	private String dtkDetailRefreshEnabled;

	@Column(name = "dtk_admin_base_url")
	private String dtkAdminBaseUrl;

	@Column(name = "dtk_admin_api_key")
	private String dtkAdminApiKey;

	@Column(name = "dtk_admin_watchlist_sync_enabled")
	private String dtkAdminWatchlistSyncEnabled;

	public Integer getId() {
		return id;
	}

	public void setId(Integer id) {
		this.id = id;
	}

	public String getApptoken() {
		return apptoken;
	}

	public void setApptoken(String apptoken) {
		this.apptoken = apptoken;
	}

	public String getIpauth() {
		return ipauth;
	}

	public void setIpauth(String ipauth) {
		this.ipauth = ipauth;
	}

	public String getOpenprocesshistory() {
		return openprocesshistory;
	}

	public void setOpenprocesshistory(String openprocesshistory) {
		this.openprocesshistory = openprocesshistory;
	}

	public String getTaskcron() {
		return taskcron;
	}

	public void setTaskcron(String taskcron) {
		this.taskcron = taskcron;
	}

	public String getGeneratenfo() {
		return generatenfo;
	}

	public void setGeneratenfo(String generatenfo) {
		this.generatenfo = generatenfo;
	}

	public String getAgenttype() {
		return agenttype;
	}

	public void setAgenttype(String agenttype) {
		this.agenttype = agenttype;
	}

	public String getAgentaddress() {
		return agentaddress;
	}

	public void setAgentaddress(String agentaddress) {
		this.agentaddress = agentaddress;
	}

	public String getAgentport() {
		return agentport;
	}

	public void setAgentport(String agentport) {
		this.agentport = agentport;
	}

	public String getAgentaccpass() {
		return agentaccpass;
	}

	public void setAgentaccpass(String agentaccpass) {
		this.agentaccpass = agentaccpass;
	}

	public String getUseragent() {
		return useragent;
	}

	public void setUseragent(String useragent) {
		this.useragent = useragent;
	}

	public String getMcpTokenHash() {
		return mcpTokenHash;
	}

	public void setMcpTokenHash(String mcpTokenHash) {
		this.mcpTokenHash = mcpTokenHash;
	}

	public String getReadonlytoken() {
		return readonlytoken;
	}

	public void setReadonlytoken(String readonlytoken) {
		this.readonlytoken = readonlytoken;
	}

	public String getFrontend() {
		return frontend;
	}

	public void setFrontend(String frontend) {
		this.frontend = frontend;
	}

	public String getMediahomemode() {
		return mediahomemode;
	}

	public void setMediahomemode(String mediahomemode) {
		this.mediahomemode = mediahomemode;
	}

	public String getMediafeedmuted() {
		return mediafeedmuted;
	}

	public void setMediafeedmuted(String mediafeedmuted) {
		this.mediafeedmuted = mediafeedmuted;
	}

	public String getMediafeedsource() {
		return mediafeedsource;
	}

	public void setMediafeedsource(String mediafeedsource) {
		this.mediafeedsource = mediafeedsource;
	}

	public String getVideolistsortfield() {
		return videolistsortfield;
	}

	public void setVideolistsortfield(String videolistsortfield) {
		this.videolistsortfield = videolistsortfield;
	}

	public String getVideolistsortorder() {
		return videolistsortorder;
	}

	public void setVideolistsortorder(String videolistsortorder) {
		this.videolistsortorder = videolistsortorder;
	}

	public String getGraphiclistsortfield() {
		return graphiclistsortfield;
	}

	public void setGraphiclistsortfield(String graphiclistsortfield) {
		this.graphiclistsortfield = graphiclistsortfield;
	}

	public String getGraphiclistsortorder() {
		return graphiclistsortorder;
	}

	public void setGraphiclistsortorder(String graphiclistsortorder) {
		this.graphiclistsortorder = graphiclistsortorder;
	}

	public String getHlsenable() {
		return hlsenable;
	}

	public void setHlsenable(String hlsenable) {
		this.hlsenable = hlsenable;
	}

	public String getHlsmode() {
		return hlsmode;
	}

	public void setHlsmode(String hlsmode) {
		this.hlsmode = hlsmode;
	}

	public String getHlsidlewindow() {
		return hlsidlewindow;
	}

	public void setHlsidlewindow(String hlsidlewindow) {
		this.hlsidlewindow = hlsidlewindow;
	}

	public String getHlsconcurrency() {
		return hlsconcurrency;
	}

	public void setHlsconcurrency(String hlsconcurrency) {
		this.hlsconcurrency = hlsconcurrency;
	}

	public String getHlsprivacyenabled() {
		return hlsprivacyenabled;
	}

	public void setHlsprivacyenabled(String hlsprivacyenabled) {
		this.hlsprivacyenabled = hlsprivacyenabled;
	}

	public String getHlssegmentseconds() {
		return hlssegmentseconds;
	}

	public void setHlssegmentseconds(String hlssegmentseconds) {
		this.hlssegmentseconds = hlssegmentseconds;
	}

	public String getYtdlpmode() {
		return ytdlpmode;
	}

	public void setYtdlpmode(String ytdlpmode) {
		this.ytdlpmode = ytdlpmode;
	}

	public String getNfonetaddr() {
		return nfonetaddr;
	}

	public void setNfonetaddr(String nfonetaddr) {
		this.nfonetaddr = nfonetaddr;
	}

	public String getRangenum() {
		return rangenum;
	}

	public void setRangenum(String rangenum) {
		this.rangenum = rangenum;
	}

	public String getDanmudown() {
		return danmudown;
	}

	public void setDanmudown(String danmudown) {
		this.danmudown = danmudown;
	}

	public String getHiddenplatforms() {
		return hiddenplatforms;
	}

	public void setHiddenplatforms(String hiddenplatforms) {
		this.hiddenplatforms = hiddenplatforms;
	}

	public String getFilenametemplate() {
		return filenametemplate;
	}

	public void setFilenametemplate(String filenametemplate) {
		this.filenametemplate = filenametemplate;
	}

	public String getF2logfullonerror() {
		return f2logfullonerror;
	}

	public void setF2logfullonerror(String f2logfullonerror) {
		this.f2logfullonerror = f2logfullonerror;
	}

	public String getF2logmasksensitive() {
		return f2logmasksensitive;
	}

	public void setF2logmasksensitive(String f2logmasksensitive) {
		this.f2logmasksensitive = f2logmasksensitive;
	}

	public String getF2logmaxpreview() {
		return f2logmaxpreview;
	}

	public void setF2logmaxpreview(String f2logmaxpreview) {
		this.f2logmaxpreview = f2logmaxpreview;
	}

	public String getMediapreviewlimit() {
		return mediapreviewlimit;
	}

	public void setMediapreviewlimit(String mediapreviewlimit) {
		this.mediapreviewlimit = mediapreviewlimit;
	}

	public String getCollecttaskintervalms() {
		return collecttaskintervalms;
	}

	public void setCollecttaskintervalms(String collecttaskintervalms) {
		this.collecttaskintervalms = collecttaskintervalms;
	}

	public String getCollectitemintervalms() {
		return collectitemintervalms;
	}

	public void setCollectitemintervalms(String collectitemintervalms) {
		this.collectitemintervalms = collectitemintervalms;
	}

	public String getDouyinapiurls() {
		return douyinapiurls;
	}

	public void setDouyinapiurls(String douyinapiurls) {
		this.douyinapiurls = douyinapiurls;
	}

	public String getDouyinProvider() { return douyinProvider; }
	public void setDouyinProvider(String douyinProvider) { this.douyinProvider = douyinProvider; }
	public String getDtkBaseUrl() { return dtkBaseUrl; }
	public void setDtkBaseUrl(String dtkBaseUrl) { this.dtkBaseUrl = dtkBaseUrl; }
	public String getDtkApiKey() { return dtkApiKey; }
	public void setDtkApiKey(String dtkApiKey) { this.dtkApiKey = dtkApiKey; }
	public String getDtkApiPool() { return dtkApiPool; }
	public void setDtkApiPool(String dtkApiPool) { this.dtkApiPool = dtkApiPool; }
	public String getDtkTimeoutMs() { return dtkTimeoutMs; }
	public void setDtkTimeoutMs(String dtkTimeoutMs) { this.dtkTimeoutMs = dtkTimeoutMs; }
	public String getDtkDetailRefreshEnabled() { return dtkDetailRefreshEnabled; }
	public void setDtkDetailRefreshEnabled(String dtkDetailRefreshEnabled) { this.dtkDetailRefreshEnabled = dtkDetailRefreshEnabled; }
	public String getDtkAdminBaseUrl() { return dtkAdminBaseUrl; }
	public void setDtkAdminBaseUrl(String dtkAdminBaseUrl) { this.dtkAdminBaseUrl = dtkAdminBaseUrl; }
	public String getDtkAdminApiKey() { return dtkAdminApiKey; }
	public void setDtkAdminApiKey(String dtkAdminApiKey) { this.dtkAdminApiKey = dtkAdminApiKey; }
	public String getDtkAdminWatchlistSyncEnabled() { return dtkAdminWatchlistSyncEnabled; }
	public void setDtkAdminWatchlistSyncEnabled(String dtkAdminWatchlistSyncEnabled) { this.dtkAdminWatchlistSyncEnabled = dtkAdminWatchlistSyncEnabled; }

	// public String getYtdlpargs() {
	// 	return ytdlpargs;
	// }

	// public void setYtdlpargs(String ytdlpargs) {
	// 	this.ytdlpargs = ytdlpargs;
	// }

	
	
	

}
