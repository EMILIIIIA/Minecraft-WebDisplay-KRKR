// Off-screen JCEF cancels new windows before forwarding onBeforePopup.
// Use the current, managed screen for a user's new-tab navigation.
(() => {
    if (window !== window.top || !/^https?:$/.test(location.protocol) || window.WDStory) return;
    const installed = Symbol.for('webdisplays.screenLinks');
    if (window[installed]) return;
    window[installed] = true;

    const newTab = name => !['_self', '_top', '_parent'].includes(name.toLowerCase()) &&
        (!name || name === '_blank' || (name !== window.name && !window.frames[name]));
    let gestureUntil = 0;
    let used = false;
    function arm(event) {
        if (!event.isTrusted) return;
        gestureUntil = performance.now() + 1500;
        used = false;
    }
    function navigate(raw) {
        if (!raw || used || performance.now() > gestureUntil || typeof window.cefQuery !== 'function') return false;
        let url;
        try { url = new URL(raw, document.baseURI); } catch { return false; }
        if (!/^https?:$/.test(url.protocol) || url.username || url.password || url.href.length > 8192) return false;
        used = true;
        window.cefQuery({request: 'WebDisplays_OpenLink:' + url.href, persistent: false,
            onSuccess() {}, onFailure() {}});
        return true;
    }
    // Delegate to the document so infinite scroll and SPA updates work too.
    function follow(event) {
        if (!event.isTrusted || event.defaultPrevented || event.button > 1) return;
        arm(event);
        const link = event.composedPath().find(node => node instanceof HTMLAnchorElement || node instanceof HTMLAreaElement);
        if (!link || !link.hasAttribute('href') || link.hasAttribute('download')) return;
        const name = link.getAttribute('target') ?? document.querySelector('base[target]')?.target ?? '';
        if (!(name && newTab(name)) && !(event.ctrlKey || event.metaKey || event.shiftKey || event.button === 1)) return;
        if (navigate(link.href)) event.preventDefault();
    }
    window.addEventListener('pointerdown', arm, true);
    window.addEventListener('keydown', arm, true);
    window.addEventListener('click', follow, true);
    window.addEventListener('auxclick', follow, true);
    const original = window.open;
    window.open = function(url, target = '_blank', ...rest) {
        if (!newTab(String(target))) return original.call(this, url, target, ...rest);
        navigate(url);
        return null;
    };
})();
