// Runs in the top frame. Only reports ready, seekable VOD, never a guessed time of zero.
((cmd) => {
    if (typeof window.cefQuery !== 'function') return;
    function report(result) {
        window.cefQuery({request:'WebDisplays_Media' + JSON.stringify({probe:cmd.probe, ...result}),
            persistent:false, onSuccess:()=>{}, onFailure:()=>{}});
    }
    try {
        const youtube = cmd.site === 'YOUTUBE' || cmd.site === 'YOUTUBE_EMBED';
        const root = youtube && (document.getElementById('movie_player') || document.querySelector('.html5-video-player'));
        if (youtube && (!root || root.classList.contains('ad-showing') ||
            document.querySelector('.ytp-ad-player-overlay'))) return;
        const yt = root && typeof root.getPlayerState === 'function' && typeof root.seekTo === 'function';
        let v;
        if (!yt) {
            // Bilibili uses both native HTMLVideoElement and a bwp-video media element.
            const priority = '.bpx-player-video-wrap video,.bpx-player-video-wrap bwp-video,' +
                '#bilibili-player video,#bilibili-player bwp-video,.bilibili-player-video video,' +
                '.bpx-player-container video,.bpx-player-container bwp-video';
            const scope = root || document;
            let candidates = cmd.site === 'BILIBILI' ? [...scope.querySelectorAll(priority)] : [];
            if (!candidates.length) candidates = [...scope.querySelectorAll('video,bwp-video')];
            const area = el => { const r = el.getBoundingClientRect(); return r.width * r.height; };
            v = candidates.filter(el => typeof el.play === 'function' && typeof el.pause === 'function' &&
                typeof el.paused === 'boolean' && Number.isFinite(el.currentTime))
                .sort((a,b) => area(b) - area(a))[0];
            if (!v || v.readyState < 2 || v.seeking) return;
        }
        const state = yt ? root.getPlayerState() : 0;
        if (yt && ![0,1,2].includes(state)) return;
        const duration = yt ? root.getDuration() : v.duration;
        const time = yt ? root.getCurrentTime() : v.currentTime;
        const paused = yt ? state !== 1 : v.paused || !!v.ended;
        const speed = (yt ? root.getPlaybackRate?.() : v.playbackRate) || 1;
        if (!Number.isFinite(duration) || duration <= 0 || !Number.isFinite(time)) return;
        if (!cmd.follow) { report({time,paused,speed}); return; }

        const target = Math.max(0,Math.min(duration,cmd.time));
        const tolerance = cmd.paused ? Math.min(0.2,cmd.tolerance) : cmd.tolerance;
        if ((cmd.seek && Math.abs(time-target) > 0.08) || Math.abs(time-target) > tolerance) {
            if (yt) root.seekTo(target,true);
            else v.currentTime = target;
        }
        if (Math.abs(speed-cmd.speed)>0.01) {
            if (yt) root.setPlaybackRate?.(cmd.speed);
            else v.playbackRate = cmd.speed;
        }
        if (cmd.paused !== paused) {
            if (cmd.paused) {
                if (yt) root.pauseVideo(); else v.pause();
            } else {
                if (yt) root.playVideo();
                else {
                    const promise = v.play();
                    if (promise && promise.then) {
                        promise.then(()=>report({applied:true})).catch(()=>report({applied:false}));
                        return;
                    }
                }
            }
        }
        report({applied:true});
    } catch (_) { /* The next timed poll retries player replacement or delayed readiness. */ }
})
