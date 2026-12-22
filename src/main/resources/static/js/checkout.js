// 结账页：切换国家或应用优惠码时重新计算运费和合计
(function () {
    'use strict';
    var select = document.getElementById('country');
    if (!select) return;
    var en = document.documentElement.lang === 'en';
    select.addEventListener('change', function () {
        var region = document.getElementById('region');
        fetch('/checkout/shipping?country=' + encodeURIComponent(select.value) + '&couponCode=' + encodeURIComponent(document.getElementById('couponCode').value)
            + '&region=' + encodeURIComponent(region ? region.value : ''), {headers: {'Accept': 'application/json'}})
            .then(function (res) { if (!res.ok) throw new Error(en ? 'Network error. Please try again.' : '网络错误，请重试'); return res.json(); })
            .then(function (d) {
                document.getElementById('couponFeedback').textContent = d.couponError || '';
                document.getElementById('couponDiscount').textContent = d.discount ? (en ? 'Discount ' : '优惠 ') + d.discount : '';
                document.getElementById('shippingFee').textContent = d.shipping;
                document.getElementById('grandTotal').textContent = d.total;
                // 销售税：按国家 / 州计算，没有税时隐藏这一行；按州收税但没填州时提示
                document.getElementById('taxRow').hidden = !d.tax;
                document.getElementById('taxAmount').textContent = d.tax || '';
                document.getElementById('regionNotice').hidden = !d.regionRequired;
                document.getElementById('freeHint').textContent = d.freeHint || '';
                var notice = document.getElementById('shipNotice');
                notice.textContent = d.notice || '';
                notice.style.display = d.deliverable ? 'none' : '';
                document.getElementById('submitOrder').disabled = !d.deliverable;
            }).catch(function (e) { document.getElementById('couponFeedback').textContent = e.message; });
    });
    // 美国、加拿大给出州 / 省代码候选（服务器也会核对，乱填的代码不能下单）
    function loadRegions() {
        var list = document.getElementById('region-options');
        if (!list) return;
        fetch('/api/regions?country=' + encodeURIComponent(select.value), {headers: {'Accept': 'application/json'}})
            .then(function (res) { return res.ok ? res.json() : []; })
            .then(function (regions) {
                list.replaceChildren();
                regions.forEach(function (r) {
                    var option = document.createElement('option');
                    option.value = r.code;
                    option.label = r.code + ' · ' + r.name;
                    list.append(option);
                });
            })
            .catch(function () { list.replaceChildren(); });
    }
    select.addEventListener('change', loadRegions);
    loadRegions();
    // 城市、邮编是否必填随国家变化（服务器也会核对）
    function updateRequired() {
        var city = document.getElementById('city');
        var postal = document.getElementById('postalCode');
        if (city) city.required = city.dataset.optionalCountries.split(',').indexOf(select.value) < 0;
        if (postal) postal.required = postal.dataset.requiredCountries.split(',').indexOf(select.value) >= 0;
    }
    select.addEventListener('change', updateRequired);
    updateRequired();
    var regionInput = document.getElementById('region');
    if (regionInput) {
        regionInput.addEventListener('change', function () { select.dispatchEvent(new Event('change')); });
    }
    var apply = document.getElementById('applyCoupon');
    if (apply) {
        apply.addEventListener('click', function () { select.dispatchEvent(new Event('change')); });
    }
})();
