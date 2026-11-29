package com.flower.spirit.service;

/** SQL predicates for the download center's named error filters, including older queue records. */
public enum DownloadErrorType {
	COOLDOWN("%s IN ('DTK_NODE_COOLDOWN','DOUYIN_GLOBAL_COOLDOWN') OR %s LIKE '%%dtk 节点仍在冷却%%'"),
	DOWNLOAD_TARGET_EXISTS("%s='DOWNLOAD_TARGET_EXISTS' OR %s LIKE '%%download target already exists:%%'"),
	REMOTE_UNAVAILABLE("%s IN ('DTK_WORK_NOT_FOUND','F2_WORK_UNAVAILABLE') OR %s LIKE '%%dtk api http status=404, endpoint=/api/v1/douyin/video,%%'"),
	UPSTREAM_CHALLENGE("%s='UPSTREAM_CHALLENGE' OR %s LIKE '%%upstream challenge%%'"),
	HTTP2_STREAM_RESET("%s='HTTP2_STREAM_RESET' OR %s LIKE '%%stream was reset: internal_error%%'"),
	TLS_CONNECTION_CLOSED("%s='TLS_CONNECTION_CLOSED' OR %s LIKE '%%ssl peer shut down incorrectly%%'");

	private final String predicate;

	DownloadErrorType(String predicate) {
		this.predicate = predicate;
	}

	/** Classifies only the known failure signatures; null means use the broader fallback category. */
	public static DownloadErrorType fromMessage(String message) {
		if (message == null) return null;
		String normalized = message.toLowerCase(java.util.Locale.ROOT);
		if (normalized.contains("upstream challenge")) return UPSTREAM_CHALLENGE;
		if (normalized.contains("stream was reset: internal_error")) return HTTP2_STREAM_RESET;
		if (normalized.contains("ssl peer shut down incorrectly")) return TLS_CONNECTION_CLOSED;
		return null;
	}
	/** Column names are supplied by the application's fixed SQL branches. */
	public String sql(String codeColumn, String messageColumn) {
		return "(" + predicate.formatted(codeColumn, "LOWER(COALESCE(" + messageColumn + ",''))") + ")";
	}
}
