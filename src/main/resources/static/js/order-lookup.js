// 订单查询：凭订单号和邮箱验证码查看订单、物流和售后进度，调用 /api/orders/lookup
(() => {
    'use strict';

    const el = (id) => document.getElementById(id);
    const en = document.body.dataset.english === 'true';
    const text = (zh, english) => (en ? english : zh);
    const feedback = (message) => {
        el('feedback').textContent = message;
    };
    let csrf;
    let challenge;
    async function request(path, method = 'GET', body) {
        const response = await fetch('/api/customer/orders' + path, {
            method,
            credentials: 'same-origin',
            headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf || ''},
            body: body === undefined ? undefined : JSON.stringify(body)
        });
        const data = await response.json().catch(() => ({}));
        if (!response.ok) {
            throw new Error(data.message || text('请求失败，请稍后重试', 'Request failed. Please retry.'));
        }
        return data;
    }
    const ready = request('/session').then((data) => {
        csrf = data.csrf;
    });
    async function run(form, action) {
        const button = form.querySelector('button');
        button.disabled = true;
        try {
            await ready;
            await action();
        } catch (error) {
            feedback(error.message);
        } finally {
            button.disabled = false;
        }
    }
    function item(list, content) {
        const li = document.createElement('li');
        li.textContent = content;
        list.append(li);
    }
    const states = {
        REQUESTED: ['待审核', 'Awaiting review'],
        AWAITING_RETURN: ['请寄回商品', 'Please return the item'],
        RETURN_SHIPPED: ['退货运输中', 'Return in transit'],
        PROCESSING: ['退款处理中', 'Refund processing'],
        MANUAL_REQUIRED: ['等待线下退款', 'Awaiting manual refund'],
        SUCCEEDED: ['退款完成', 'Refund completed'],
        REJECTED: ['已驳回', 'Rejected'],
        FAILED: ['处理异常，等待商家核查', 'Requires merchant review']
    };
    // 接口里的失败说明是中英文双语（邮件也用），页面上只显示顾客当前的语言
    const noteOf = (state, note) =>
        state === 'FAILED'
            ? text(
                  '退款遇到问题，商家正在处理',
                  'There was a problem with your refund. The store is working on it.'
              )
            : note;
    let returnCaseId = null;
    const invoiceStates = {
        REQUESTED: ['已申请，等待商家开具（可以修改后重新提交）', 'Requested. You can still edit it.'],
        ISSUED: ['已开具', 'Issued'],
        REJECTED: ['被退回，请修改后重新提交', 'Returned. Please correct and resubmit.']
    };
    // 发票：付款后可以申请；被退回或待开具时可以修改；开具后下载
    function renderInvoice(o, inv) {
        const payable = o.paidAt && !['CANCELLED', 'REFUNDED'].includes(o.status);
        el('invoice-section').hidden = !payable && !inv;
        el('invoice-status').textContent = inv
            ? text(...invoiceStates[inv.state]) + ' · ' + inv.title + (inv.note ? ' · ' + inv.note : '')
            : text('付款后可以申请发票。', 'You can request an invoice for this paid order.');
        el('invoice-download').hidden = !(inv && inv.state === 'ISSUED');
        el('invoice-download').href = '/api/customer/orders/current/invoice/file';
        el('invoice-form').hidden = !payable || (inv && inv.state === 'ISSUED');
        el('invoice-type').value = inv ? inv.titleType : 'PERSONAL';
        el('invoice-title').value = inv ? inv.title : o.customerName;
        el('invoice-taxno').value = inv && inv.taxNo ? inv.taxNo : '';
        el('invoice-email').value = inv ? inv.email : o.email || '';
        el('invoice-taxno-field').hidden = el('invoice-type').value !== 'COMPANY';
    }
    async function load() {
        const data = await request('/current');
        const o = data.order;
        el('result').hidden = false;
        el('verify').hidden = true;
        el('lookup').hidden = true;
        el('order-title').textContent = text('订单 ', 'Order ') + o.orderNo;
        el('order-status').textContent = en ? o.status : o.statusLabel;
        el('order-total').textContent =
            o.currency + ' ' + o.total + (Number(o.discountAmount) > 0 ? ' · 优惠 / Discount ' + o.discountAmount : '') +
            (Number(o.taxAmount) > 0 ? ' · ' + text('含销售税 ', 'incl. sales tax ') + o.taxAmount : '') +
            (Number(o.refundedAmount) > 0 ? ' · ' + text('已退款 ', 'Refunded ') + o.refundedAmount : '');
        el('order-address').textContent = o.customerName + ' · ' + o.address;
        el('order-items').replaceChildren();
        o.items.forEach((i) =>
            item(el('order-items'), i.productName + ' × ' + i.quantity + ' · ' + o.currency + ' ' + i.subtotal)
        );
        el('shipment').textContent = o.trackingNumber
            ? o.carrier + ' · ' + o.trackingNumber
            : text('等待发货', 'Awaiting shipment');
        el('tracking').hidden = !o.trackingUrl;
        if (o.trackingUrl) el('tracking').href = o.trackingUrl;
        el('cases').replaceChildren();
        if (!data.cases.length) item(el('cases'), text('暂无售后申请', 'No after-sales requests.'));
        data.cases.forEach((c) =>
            item(
                el('cases'),
                (states[c.state] ? text(...states[c.state]) : c.state) +
                    (c.refundAmount ? ' · ' + text('退款 ', 'Refund ') + o.currency + ' ' + c.refundAmount : '') +
                    ' · ' +
                    c.reason +
                    (c.decisionNote ? ' · ' + noteOf(c.state, c.decisionNote) : '') +
                    '\n' +
                    c.history
                        .map(
                            (h, i) =>
                                h.createdAt.replace('T', ' ').slice(0, 16) +
                                ' · ' +
                                (states[h.state] ? text(...states[h.state]) : h.state) +
                                // 最后一条的备注就是上面摘要里的那句，不再重复
                                (h.note && !(i === c.history.length - 1 && h.note === c.decisionNote)
                                    ? ' · ' + noteOf(h.state, h.note)
                                    : '')
                        )
                        .join('\n')
            )
        );
        // 同一时间只能有一个处理中的售后；部分退款完成后，还有可退金额时可以再申请
        const active = data.cases.some((c) => !['REJECTED', 'SUCCEEDED'].includes(c.state));
        el('after-sales').hidden =
            active ||
            Number(o.refundableAmount) <= 0 ||
            !['PLACED', 'PAID', 'SHIPPED', 'COMPLETED'].includes(o.status);
        renderInvoice(o, data.invoice);
        const waiting = data.cases.find((c) => ['AWAITING_RETURN', 'RETURN_SHIPPED'].includes(c.state));
        returnCaseId = waiting ? waiting.id : null;
        el('return-shipment').hidden = !waiting;
        if (waiting) {
            el('return-carrier').value = waiting.returnCarrier || '';
            el('return-tracking').value = waiting.returnTracking || '';
        }
    }
    el('lookup').addEventListener('submit', (event) => {
        event.preventDefault();
        run(el('lookup'), async () => {
            const data = await request('/code', 'POST', {
                orderNo: el('number').value.trim(),
                email: el('email').value.trim()
            });
            challenge = data.challenge;
            el('verify').hidden = false;
            feedback(
                text(
                    '信息匹配时，验证码会发送至下单邮箱，10 分钟内有效。',
                    'If the details match, a code will arrive by email. It expires in 10 minutes.'
                )
            );
        });
    });
    el('verify').addEventListener('submit', (event) => {
        event.preventDefault();
        run(el('verify'), async () => {
            await request('/verify', 'POST', {challenge, code: el('code').value.trim()});
            feedback('');
            await load();
        });
    });
    el('after-sales').addEventListener('submit', (event) => {
        event.preventDefault();
        run(el('after-sales'), async () => {
            await request('/current/after-sales', 'POST', {reason: el('reason').value});
            feedback(text('申请已提交，等待商家审核。', 'Request submitted for merchant review.'));
            await load();
        });
    });
    el('invoice-type').addEventListener('change', () => {
        el('invoice-taxno-field').hidden = el('invoice-type').value !== 'COMPANY';
    });
    el('invoice-form').addEventListener('submit', (event) => {
        event.preventDefault();
        run(el('invoice-form'), async () => {
            await request('/current/invoice', 'POST', {
                titleType: el('invoice-type').value,
                title: el('invoice-title').value.trim(),
                taxNo: el('invoice-taxno').value.trim(),
                email: el('invoice-email').value.trim()
            });
            feedback(text('发票申请已提交，开具后会发邮件通知您。', 'Invoice requested. We will email you when it is ready.'));
            await load();
        });
    });
    el('return-shipment').addEventListener('submit', (event) => {
        event.preventDefault();
        run(el('return-shipment'), async () => {
            await request('/current/after-sales/' + returnCaseId + '/return', 'POST', {
                carrier: el('return-carrier').value.trim(),
                trackingNumber: el('return-tracking').value.trim()
            });
            feedback(text('退货物流已提交，商家收到商品后会尽快退款。', 'Return tracking submitted. We will refund once the item arrives.'));
            await load();
        });
    });
    el('refresh').addEventListener('click', () => load().catch((e) => feedback(e.message)));
    el('exit').addEventListener('click', async () => {
        try {
            await request('/session', 'DELETE');
            location.reload();
        } catch (e) {
            feedback(e.message);
        }
    });
    ready
        .then(() => {
            if (new URLSearchParams(location.search).get('current') === '1') return load();
        })
        .catch((error) => feedback(error.message));
})();
