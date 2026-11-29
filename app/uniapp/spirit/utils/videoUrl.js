export function normalizeVideoPath(rawPath, serveraddr, serverport, token) {
	if (!rawPath) return ''
	if (/^https?:\/\//i.test(rawPath)) return rawPath
	let p = String(rawPath).replace(/\\/g, '/')
	const queryIndex = p.indexOf('?')
	const pathPart = queryIndex >= 0 ? p.slice(0, queryIndex) : p
	const queryPart = queryIndex >= 0 ? p.slice(queryIndex + 1) : ''
	const normalizedPath = (pathPart.startsWith('/') ? pathPart : '/' + pathPart).replace(/\/+/g, '/')
	const encodedPath = normalizedPath.split('/').map(segment => encodeURIComponent(segment)).join('/')
	const address = String(serveraddr || '').replace(/\/+$/, '')
	const port = String(serverport || '').trim()
	const hasPort = /:\d+$/.test(address)
	const origin = port && !hasPort ? `${address}:${port}` : address
	const query = [queryPart, token ? `apptoken=${encodeURIComponent(token)}` : ''].filter(Boolean).join('&')
	return `${origin}${encodedPath}${query ? `?${query}` : ''}`
}

export function resolvePlayableSource(video, playbackSourceMode = 'prefer_mp4') {
	if (!video) return ''
	const playurl = video.playurl || video.hlsUrl || ''
	const mp4 = video.videounrealaddr || video.mp4Url || video.playSrc || ''
	const isHls = /\.m3u8(\?|$)/i.test(playurl)
	if (playbackSourceMode === 'mp4_only') return mp4 || ''
	if (playbackSourceMode === 'hls_only') return (isHls ? playurl : '') || playurl || ''
	if (playbackSourceMode === 'prefer_hls') return (isHls ? playurl : '') || mp4 || playurl || ''
	return mp4 || playurl || ''
}
