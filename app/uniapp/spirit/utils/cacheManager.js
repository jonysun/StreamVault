const CACHE_INDEX_KEY = 'SV_VIDEO_CACHE_INDEX'
const CACHE_SETTINGS_KEY = 'SV_CACHE_SETTINGS'
const inflightDownloads = new Map()
const downloadQueue = []
const activeJobs = new Map()
const maxConcurrentDownloads = 2
let activeDownloads = 0
let nextPrefetchGeneration = 1
let nextQueueSequence = 1
const cancelledGenerations = new Set()

const DEFAULT_SETTINGS = {
	maxCount: 10,
	maxSizeMB: 1024,
	wifiOnly: true,
	allowPrivacy: true,
	enabled: true,
	feedSwipeDuration: 220,
	feedPreloadNeighbors: 1,
	feedPrefetchCount: 6,
	feedPlayDelayMs: 40,
	playbackSourceMode: 'prefer_mp4',
	appTheme: 'light',
	playbackMode: 'autonext'
}

function readIndex() {
	return uni.getStorageSync(CACHE_INDEX_KEY) || {}
}

function writeIndex(index) {
	uni.setStorageSync(CACHE_INDEX_KEY, index || {})
}

function readSettings() {
	const s = uni.getStorageSync(CACHE_SETTINGS_KEY) || {}
	return Object.assign({}, DEFAULT_SETTINGS, s)
}

function writeSettings(settings) {
	uni.setStorageSync(CACHE_SETTINGS_KEY, Object.assign({}, DEFAULT_SETTINGS, settings || {}))
}

function now() {
	return Date.now()
}

function toBytes(mb) {
	return Math.max(1, parseInt(mb || 0, 10)) * 1024 * 1024
}

function canCacheByPrivacy(video, settings) {
	if (!video) return false
	if (settings.allowPrivacy) return true
	return String(video.videoprivacy || '') !== '1'
}

function checkNetworkAllowed(settings) {
	return new Promise((resolve) => {
		if (!settings.wifiOnly) {
			resolve(true)
			return
		}
		uni.getNetworkType({
			success: (res) => resolve(res.networkType === 'wifi'),
			fail: () => resolve(false)
		})
	})
}

function getCacheKey(video) {
	if (!video) return ''
	if (video.id != null) return String(video.id)
	if (video.videoid) return String(video.videoid)
	return String(video.playSrc || video.playurl || video.videounrealaddr || '')
}

function getTotalSize(index) {
	let t = 0
	Object.keys(index).forEach((k) => {
		const item = index[k]
		if (item && item.size) t += Number(item.size)
	})
	return t
}

function evictIfNeeded() {
	const settings = readSettings()
	let index = readIndex()
	const keys = Object.keys(index)
	if (keys.length === 0) return
	const maxCount = Math.max(1, parseInt(settings.maxCount || 10, 10))
	const maxSize = toBytes(settings.maxSizeMB || 1024)
	let total = getTotalSize(index)
	if (keys.length <= maxCount && total <= maxSize) return

	const list = keys.map((k) => ({ key: k, ...index[k] }))
	list.sort((a, b) => (a.lastAccess || 0) - (b.lastAccess || 0))

	for (let i = 0; i < list.length; i++) {
		const item = list[i]
		if (Object.keys(index).length <= maxCount && total <= maxSize) break
		if (item.path) {
			uni.removeSavedFile({ filePath: item.path })
		}
		total -= Number(item.size || 0)
		delete index[item.key]
	}
	writeIndex(index)
}

function getPlayableUrl(video) {
	const key = getCacheKey(video)
	if (!key) return video.playSrc || video.playurl || video.videounrealaddr || ''
	const index = readIndex()
	const item = index[key]
	if (!item || !item.path) return video.playSrc || video.playurl || video.videounrealaddr || ''
	item.lastAccess = now()
	index[key] = item
	writeIndex(index)
	return item.path
}

function isGenerationCancelled(generation) {
	return generation != null && cancelledGenerations.has(generation)
}

function downloadOne(video, generation, onTask) {
	return new Promise(async (resolve) => {
		if (isGenerationCancelled(generation)) {
			resolve(false)
			return
		}
		const settings = readSettings()
		if (!settings.enabled) {
			resolve(false)
			return
		}
		if (!canCacheByPrivacy(video, settings)) {
			resolve(false)
			return
		}
		const allowed = await checkNetworkAllowed(settings)
		if (!allowed || isGenerationCancelled(generation)) {
			resolve(false)
			return
		}
		const key = getCacheKey(video)
		if (!key) {
			resolve(false)
			return
		}
		let index = readIndex()
		if (index[key] && index[key].path) {
			index[key].lastAccess = now()
			writeIndex(index)
			resolve(true)
			return
		}

		const remote = video.playSrc || video.playurl || video.videounrealaddr
		if (!remote || /\.m3u8(?:\?|$)/i.test(remote)) {
			resolve(false)
			return
		}

		const task = uni.downloadFile({
			url: remote,
			success: (res) => {
				if (res.statusCode !== 200 || !res.tempFilePath) {
					resolve(false)
					return
				}
				uni.saveFile({
					tempFilePath: res.tempFilePath,
					success: (saved) => {
						index = readIndex()
						index[key] = {
							path: saved.savedFilePath,
							size: Number(res.totalBytesWritten || 0),
							lastAccess: now(),
							createdAt: now()
						}
						writeIndex(index)
						evictIfNeeded()
						resolve(true)
					},
					fail: () => resolve(false)
				})
			},
			fail: () => resolve(false)
		})
		if (typeof onTask === 'function') onTask(task)
	})
}

function beginPrefetchGeneration() {
	const generation = nextPrefetchGeneration++
	return generation
}

function cancelPrefetchGeneration(generation) {
	if (generation == null) return
	cancelledGenerations.add(generation)
	for (let i = downloadQueue.length - 1; i >= 0; i--) {
		if (downloadQueue[i].generation !== generation) continue
		const job = downloadQueue.splice(i, 1)[0]
		job.resolve(false)
		inflightDownloads.delete(job.key)
	}
	activeJobs.forEach((job) => {
		if (job.generation !== generation || !job.task || typeof job.task.abort !== 'function') return
		if (inflightDownloads.get(job.key) === job.promise) inflightDownloads.delete(job.key)
		job.task.abort()
	})
	if (cancelledGenerations.size > 32) {
		const oldest = cancelledGenerations.values().next().value
		cancelledGenerations.delete(oldest)
	}
}

function prefetchOne(video, options = {}) {
	const key = getCacheKey(video)
	const generation = options.generation == null ? null : options.generation
	const priority = Number(options.priority || 0)
	if (!key) return downloadOne(video, generation)
	if (inflightDownloads.has(key)) return inflightDownloads.get(key)
	let resolveTask
	const task = new Promise(resolve => {
		resolveTask = resolve
	})
	inflightDownloads.set(key, task)
	downloadQueue.push({ key, video, resolve: resolveTask, promise: task, generation, priority, sequence: nextQueueSequence++ })
	downloadQueue.sort((a, b) => a.priority - b.priority || a.sequence - b.sequence)
	pumpDownloadQueue()
	return task
}

function pumpDownloadQueue() {
	while (activeDownloads < maxConcurrentDownloads && downloadQueue.length > 0) {
		const job = downloadQueue.shift()
		activeDownloads += 1
		activeJobs.set(job.key, job)
		downloadOne(job.video, job.generation, (task) => { job.task = task }).then((result) => {
			job.resolve(result)
		}, () => {
			job.resolve(false)
		}).then(() => {
			if (inflightDownloads.get(job.key) === job.promise) inflightDownloads.delete(job.key)
			activeJobs.delete(job.key)
			activeDownloads -= 1
			pumpDownloadQueue()
		})
	}
}

async function prefetchVideos(videos, options = {}) {
	if (!videos || videos.length === 0) return
	const settings = readSettings()
	const prefetchCount = Math.max(1, Math.min(12, parseInt(settings.feedPrefetchCount || 6, 10)))
	const generation = options.generation == null ? beginPrefetchGeneration() : options.generation
	if (isGenerationCancelled(generation)) return
	const tasks = videos.slice(0, prefetchCount)
	// 下一条优先
	// eslint-disable-next-line no-await-in-loop
	await prefetchOne(tasks[0], { generation, priority: 0 })
	const rest = tasks.slice(1)
	for (let i = 0; i < rest.length; i++) {
		if (isGenerationCancelled(generation)) return
		// Keep the later entries queued behind the next video while allowing
		// the global pump to enforce the download concurrency limit.
		prefetchOne(rest[i], { generation, priority: 10 + i })
	}
}

function clearAll() {
	const index = readIndex()
	Object.keys(index).forEach((k) => {
		const item = index[k]
		if (item && item.path) {
			uni.removeSavedFile({ filePath: item.path })
		}
	})
	writeIndex({})
}

function getStats() {
	const index = readIndex()
	return {
		count: Object.keys(index).length,
		sizeBytes: getTotalSize(index)
	}
}

export default {
	readSettings,
	writeSettings,
	beginPrefetchGeneration,
	cancelPrefetchGeneration,
	getPlayableUrl,
	prefetchOne,
	prefetchVideos,
	clearAll,
	getStats,
	evictIfNeeded,
	DEFAULT_SETTINGS
}
