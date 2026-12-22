// 广告统计（Google Analytics 4 / Meta Pixel）和 Cookie 同意。
// 顾客点“接受”之前不加载任何第三方脚本；拒绝或撤回后清除统计 Cookie。
(function () {
    'use strict';
    var banner = document.getElementById('cookie-banner');
    if (!banner) return;
    var gaId = banner.dataset.ga;
    var pixelId = banner.dataset.pixel;

    function consent() {
        var m = document.cookie.match(/(?:^|; )shop_consent=(granted|denied)/);
        return m ? m[1] : null;
    }
    function save(value) {
        document.cookie = 'shop_consent=' + value + '; Path=/; Max-Age=15552000; SameSite=Lax'
            + (location.protocol === 'https:' ? '; Secure' : '');
    }
    function load(src) {
        var s = document.createElement('script');
        s.async = true;
        s.src = src;
        document.head.append(s);
    }
    function clearTrackingCookies() {
        var parts = location.hostname.split('.');
        document.cookie.split('; ').forEach(function (c) {
            var name = c.split('=')[0];
            if (!/^(_ga|_gid|_gcl|_fbp$|_fbc$)/.test(name)) return;
            document.cookie = name + '=; Path=/; Max-Age=0';
            for (var i = 0; i < parts.length - 1; i++) {
                document.cookie = name + '=; Path=/; Max-Age=0; Domain=.' + parts.slice(i).join('.');
            }
        });
    }

    // 服务器在页面里放一个 [data-track] 元素，说明这一页是什么事件、有哪些商品
    function pageEvent() {
        var el = document.querySelector('[data-track]');
        if (!el) return null;
        var items = Array.prototype.map.call(el.querySelectorAll('[data-sku]'), function (i) {
            return {item_id: i.dataset.sku, item_name: i.dataset.name,
                price: Number(i.dataset.price), quantity: Number(i.dataset.quantity)};
        });
        return {type: el.dataset.track, order: el.dataset.order, value: Number(el.dataset.value),
            currency: el.dataset.currency, items: items};
    }
    var META = {view_item: 'ViewContent', add_to_cart: 'AddToCart', begin_checkout: 'InitiateCheckout', purchase: 'Purchase'};
    function send(type, e) {
        if (gaId) {
            var p = {currency: e.currency, value: e.value, items: e.items};
            if (e.order) p.transaction_id = e.order;
            window.gtag('event', type, p);
        }
        if (pixelId) {
            window.fbq('track', META[type], {
                currency: e.currency, value: e.value, content_type: 'product',
                content_ids: e.items.map(function (i) { return i.item_id; }),
                contents: e.items.map(function (i) { return {id: i.item_id, quantity: i.quantity}; })
            }, e.order ? {eventID: e.order} : {});
        }
    }
    function alreadySent(order) {
        try {
            if (localStorage.getItem('tracked-order') === order) return true;
            localStorage.setItem('tracked-order', order);
        } catch (ignored) { /* 隐私模式下不能存储，照常上报 */ }
        return false;
    }

    var started = false;
    function start() {
        if (started) return;
        started = true;
        // 付款返回页的网址里有支付会话编号，不能随网址传给统计平台
        if (/^\/checkout\/(paid|paypal\/return|cancel)/.test(location.pathname)) {
            history.replaceState(null, '', '/order-success');
        }
        if (gaId) {
            window.dataLayer = window.dataLayer || [];
            window.gtag = function () { window.dataLayer.push(arguments); };
            window.gtag('consent', 'default', {ad_storage: 'granted', analytics_storage: 'granted',
                ad_user_data: 'granted', ad_personalization: 'granted'});
            window.gtag('js', new Date());
            window.gtag('config', gaId);
            load('https://www.googletagmanager.com/gtag/js?id=' + encodeURIComponent(gaId));
        }
        if (pixelId) {
            var q = window.fbq = function () {
                if (q.callMethod) q.callMethod.apply(q, arguments); else q.queue.push(arguments);
            };
            window._fbq = q;
            q.push = q;
            q.loaded = true;
            q.version = '2.0';
            q.queue = [];
            // 关掉自动采集按钮和表单内容，只上报下面明确列出的事件
            q('set', 'autoConfig', false, pixelId);
            q('init', pixelId);
            q('track', 'PageView');
            load('https://connect.facebook.net/en_US/fbevents.js');
        }
        var e = pageEvent();
        if (!e) return;
        if (e.type !== 'purchase' || !alreadySent(e.order)) send(e.type, e);
        if (e.type === 'view_item') {
            var form = document.querySelector('form[action$="/cart/add"]');
            if (form) form.addEventListener('submit', function () {
                var quantity = Number(form.elements.quantity.value) || 1;
                var item = Object.assign({}, e.items[0], {quantity: quantity});
                send('add_to_cart', {currency: e.currency, value: Math.round(item.price * quantity * 100) / 100, items: [item]});
            });
        }
    }

    document.getElementById('cookie-accept').addEventListener('click', function () {
        save('granted');
        banner.hidden = true;
        start();
    });
    document.getElementById('cookie-decline').addEventListener('click', function () {
        var wasOn = consent() === 'granted';
        save('denied');
        clearTrackingCookies();
        banner.hidden = true;
        if (wasOn) location.reload(); // 已加载的脚本只能靠刷新停掉
    });
    document.getElementById('cookie-settings').addEventListener('click', function () {
        banner.hidden = false;
        document.getElementById('cookie-decline').focus();
    });

    if (consent() === 'granted') start();
    else if (consent() === null) banner.hidden = false;
})();
