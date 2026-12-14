function partitionSyncQueue(items) {
    const jobs = Array.isArray(items) ? items : [];

    return {
        live: jobs.filter(job =>
            ['QUEUED', 'STARTING', 'RUNNING'].includes(job.status)
        ),

        startFailures: jobs.filter(job =>
            ['FAILED', 'INTERRUPTED'].includes(job.status)
            && job.logId == null
        )
    };
}

function initSyncHistory() {
    const form = document.getElementById('sync-start-form');
    if (!form) return; 
    const base = form.action.replace(/\/start$/, '');
    const feedback = document.getElementById('sync-feedback');
    const submit = document.getElementById('sync-submit');
    const selection = document.getElementById('start-provider');
    const key = 'cineone-manual-sync:' + base;
    const watched = new Set();
    let activeId = sessionStorage.getItem(key);
    const labels = { SUCCESS: 'Thành công', FAILED: 'Thất bại', PROCESSING: 'Đang xử lý' };

    let timerInterval = null;

    // --- 1. BỘ ĐẾM THỜI GIAN TRÔI QUA (ELAPSED TIMER) ---
    function startTimer() {
        // Lưu mốc thời gian bắt đầu vào sessionStorage (nếu người dùng bấm F5 reload trang thì đồng hồ vẫn chạy tiếp chứ không bị reset về 0)
        let startTime = sessionStorage.getItem(key + ':start-time');
        if (!startTime) {
            startTime = Date.now();
            sessionStorage.setItem(key + ':start-time', startTime);
        } else {
            startTime = parseInt(startTime, 10);
        }

        if (timerInterval) clearInterval(timerInterval);

        function tick() {
            const elapsedSeconds = Math.max(0, Math.floor((Date.now() - startTime) / 1000));
            const mm = String(Math.floor(elapsedSeconds / 60)).padStart(2, '0');
            const ss = String(elapsedSeconds % 60).padStart(2, '0');
            const timerEl = document.getElementById('sync-elapsed-timer');
            if (timerEl) {
                timerEl.textContent = `${mm}:${ss}`;
            }
        }

        tick();
        timerInterval = setInterval(tick, 1000);
    }

    function stopTimer() {
        if (timerInterval) {
            clearInterval(timerInterval);
            timerInterval = null;
        }
        sessionStorage.removeItem(key + ':start-time');
    }

    // --- 2. HIỂN THỊ GIAO DIỆN ĐANG ĐỒNG BỘ 2 DÒNG ---
    function showSyncing(providerName, subMessage) {
        feedback.className = 'alert alert-info border border-info-subtle shadow-sm p-3 mb-4';
        feedback.classList.remove('d-none');
        feedback.innerHTML = `
            <div class="d-flex align-items-center">
                <div class="spinner-border spinner-border-sm text-primary me-3 flex-shrink-0" style="width: 1.75rem; height: 1.75rem;" role="status">
                    <span class="visually-hidden">Loading...</span>
                </div>
                <div class="flex-grow-1">
                    <!-- DÒNG TRÊN: Tiêu đề + Dấu ... hiệu ứng động + Thời gian trôi qua từng giây -->
                    <div class="d-flex align-items-center flex-wrap gap-2">
                        <span class="fw-bold fs-6 text-dark">
                            Đang đồng bộ ${providerName ? '[' + providerName + ']' : ''}<span class="sync-dots"></span>
                        </span>
                        <span class="badge bg-primary text-white rounded-pill px-2 py-1">
                            <i class="bi bi-clock-history me-1"></i><span id="sync-elapsed-timer">00:00</span>
                        </span>
                    </div>
                    <!-- DÒNG DƯỚI: Mô tả trạng thái chi tiết -->
                    <div class="text-muted small mt-1" id="sync-sub-status">
                        ${subMessage || 'Hệ thống đang kết nối và đồng bộ dữ liệu (phim, rạp, phòng, suất chiếu, ghế...). Quá trình này có thể mất vài chục giây, vui lòng không đóng trình duyệt.'}
                    </div>
                </div>
            </div>
        `;
        startTimer();
    }

    // --- 3. THÔNG BÁO THƯỜNG (KẾT QUẢ THÀNH CÔNG / THẤT BẠI) ---
    function notice(message, type = 'info') {
        stopTimer();
        feedback.className = 'alert alert-' + type + ' border shadow-sm p-3 mb-4';
        feedback.classList.remove('d-none');
        const icon = type === 'success' ? 'bi-check-circle-fill text-success' :
                     (type === 'danger' ? 'bi-exclamation-triangle-fill text-danger' : 'bi-info-circle-fill text-info');
        feedback.innerHTML = `
            <div class="d-flex align-items-center gap-2">
                <i class="bi ${icon} fs-5"></i>
                <div class="fw-semibold">${message}</div>
            </div>
        `;
    }

    async function request(url, options) {
        const response = await fetch(url, { ...options, headers: { Accept: 'application/json' } });
        if (response.redirected || !response.headers.get('content-type')?.includes('application/json'))
            throw new Error('Không thể đọc phản hồi. Hãy kiểm tra kết nối và phiên đăng nhập.');
        const body = await response.json();
        if (!response.ok) throw new Error(body.message || 'Không thể thực hiện thao tác. Vui lòng thử lại.');
        return body;
    }

    function pad2(n) {
        return String(n).padStart(2, '0');
    }

    function formatDateTime(value) {
        if (typeof value === 'string') {
            const m = value.match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2}):(\d{2})/);
            if (m) {
                return `${m[3]}/${m[2]}/${m[1]} ${m[4]}:${m[5]}:${m[6]}`;
            }
        } else if (Array.isArray(value) && value.length >= 6) {
            return `${pad2(value[2])}/${pad2(value[1])}/${value[0]} ${pad2(value[3])}:${pad2(value[4])}:${pad2(value[5])}`;
        }
        return null;
    }

    function formatNow() {
        const now = new Date();
        return `${pad2(now.getDate())}/${pad2(now.getMonth() + 1)}/${now.getFullYear()} ${pad2(now.getHours())}:${pad2(now.getMinutes())}:${pad2(now.getSeconds())}`;
    }

    function todayIsoDate() {
        const now = new Date();
        return `${now.getFullYear()}-${pad2(now.getMonth() + 1)}-${pad2(now.getDate())}`;
    }

    function shouldInsertRow(providerId, providerName) {
        const page = new URLSearchParams(window.location.search).get('page');
        if (page && page !== '0') return false;

        const filterStatus = document.getElementById('filter-status')?.value || '';
        if (filterStatus !== '' && filterStatus !== 'PROCESSING') return false;

        const filterProvider = document.getElementById('filter-provider');
        const filterProviderVal = filterProvider?.value || '';
        if (filterProviderVal !== '') {
            const idMatches = providerId != null && String(providerId) !== '' && filterProviderVal === String(providerId);
            const selectedFilterText = filterProvider.selectedOptions[0]?.text?.trim() || '';
            const nameMatches = Boolean(providerName) && selectedFilterText === String(providerName).trim();
            if (!idMatches && !nameMatches) return false;
        }

        const today = todayIsoDate();
        const fromVal = document.getElementById('from-date')?.value || '';
        const toVal = document.getElementById('to-date')?.value || '';
        if (fromVal && fromVal > today) return false;
        if (toVal && toVal < today) return false;

        return true;
    }

    function ensureProcessingRow({ id, providerId, providerName, createdAt, summary }) {
        const logId = String(id);
        const existing = document.querySelector('[data-sync-log="' + logId + '"]');
        if (existing) return existing;
        if (!shouldInsertRow(providerId, providerName)) return null;

        const tbody = document.getElementById('sync-logs-tbody') || document.querySelector('#sync-content table tbody');
        if (!tbody) return null;

        const emptyRow = tbody.querySelector('[data-empty-row]');
        if (emptyRow) emptyRow.remove();

        const tr = document.createElement('tr');
        tr.dataset.syncLog = logId;
        tr.dataset.syncStatus = 'PROCESSING';

        const tdTime = document.createElement('td');
        tdTime.setAttribute('data-log-time', '');
        tdTime.textContent = formatDateTime(createdAt) || formatNow();

        const tdProvider = document.createElement('td');
        tdProvider.textContent = providerName || '';

        const tdStatus = document.createElement('td');
        const badge = document.createElement('span');
        badge.setAttribute('data-log-status', '');
        badge.className = 'badge text-bg-warning';
        badge.innerHTML = '<span class="spinner-border spinner-border-sm me-1" role="status"></span>Đang xử lý<span class="sync-dots"></span>';
        tdStatus.appendChild(badge);

        const tdSummary = document.createElement('td');
        tdSummary.setAttribute('data-log-summary', '');
        tdSummary.textContent = summary || 'Đang đồng bộ…';

        const tdAction = document.createElement('td');
        tdAction.className = 'text-end pe-3';
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'btn btn-sm btn-outline-secondary';
        btn.setAttribute('data-log-detail', logId);
        btn.textContent = 'Xem chi tiết';
        tdAction.appendChild(btn);

        tr.append(tdTime, tdProvider, tdStatus, tdSummary, tdAction);
        tbody.prepend(tr);

        const rows = tbody.querySelectorAll('tr[data-sync-log]');
        if (rows.length > 10) {
            rows[rows.length - 1].remove();
        }

        const totalEl = document.getElementById('sync-total-count');
        if (totalEl) {
            const match = totalEl.textContent.match(/Tổng (\d+) lượt đồng bộ/);
            if (match) {
                totalEl.textContent = `Tổng ${parseInt(match[1], 10) + 1} lượt đồng bộ`;
            }
        }

        return tr;
    }

    function watch(id, initialProviderName) {
        id = String(id);
        if (!/^\d+$/.test(id) || watched.has(id)) return;
        watched.add(id);

        async function poll() {
            try {
                const log = await request(base + '/' + id);
                let row = document.querySelector('[data-sync-log="' + id + '"]');
                if (!row && log.status === 'PROCESSING') {
                    row = ensureProcessingRow({
                        id,
                        providerId: null,
                        providerName: log.providerName || initialProviderName,
                        createdAt: log.createdAt,
                        summary: log.summary
                    });
                }
                if (row) {
                    row.dataset.syncStatus = log.status;
                    const timeEl = row.querySelector('[data-log-time]');
                    const formattedTime = formatDateTime(log.createdAt);
                    if (timeEl && formattedTime) {
                        timeEl.textContent = formattedTime;
                    }
                    const badge = row.querySelector('[data-log-status]');
                    badge.innerHTML = log.status === 'PROCESSING' 
                        ? `<span class="spinner-border spinner-border-sm me-1" role="status"></span>Đang xử lý<span class="sync-dots"></span>`
                        : (labels[log.status] || log.status);
                    badge.className = 'badge text-bg-' + (log.status === 'SUCCESS' ? 'success' : log.status === 'FAILED' ? 'danger' : 'warning');
                    row.querySelector('[data-log-summary]').textContent = log.summary;
                }

                if (log.status !== 'PROCESSING') {
                    watched.delete(id);
                    stopTimer();
                    if (activeId === id) {
                        sessionStorage.removeItem(key);
                        sessionStorage.setItem(key + ':result', log.providerName + ': ' + labels[log.status] + '. ' + log.summary);
                        sessionStorage.setItem(key + ':result-type', log.status === 'SUCCESS' ? 'success' : 'danger');
                    }
                    window.location.reload();
                    return;
                }

                if (activeId === id) {
                    showSyncing(log.providerName || initialProviderName, log.summary);
                }
                window.setTimeout(poll, 2000);
            } catch (error) {
                notice(error.message + ' Hệ thống sẽ tự động thử lại; bạn chưa cần bấm đồng bộ lần nữa.', 'warning');
                window.setTimeout(poll, 10000);
            }
        }
        poll();
    }

    // Hiển thị kết quả của lần đồng bộ vừa kết thúc sau khi trang reload
    const result = sessionStorage.getItem(key + ':result');
    const resultType = sessionStorage.getItem(key + ':result-type') || 'info';
    if (result) {
        notice(result, resultType);
        sessionStorage.removeItem(key + ':result');
        sessionStorage.removeItem(key + ':result-type');
    }

    // Nếu đang có tiến trình đồng bộ dở dang khi vừa mở lại trang
    if (activeId) {
        showSyncing('', 'Đang theo dõi tiến trình đồng bộ...');
        watch(activeId, '');
    }
    document.querySelectorAll('[data-sync-status="PROCESSING"]').forEach(row => watch(row.dataset.syncLog, ''));

    // Bắt sự kiện khi bấm nút "Xác nhận đồng bộ"
    const queuePanel = document.getElementById('sync-queue-panel');
    let queuePolling = false, queueRefreshAgain = false, queueHasLive = false, queuePollTimer;
    let startFailureItems = [];
    let startFailurePage = 0;

    function renderStartFailures(items = startFailureItems) {
        startFailureItems = items;

        const panel = document.getElementById('sync-start-failures-panel');
        if (!panel) return;

        const provider = document.getElementById('filter-provider').value;
        const status = document.getElementById('filter-status').value;
        const from = document.getElementById('from-date').value;
        const to = document.getElementById('to-date').value;

        const dateFormat = new Intl.DateTimeFormat('en-CA', {
            timeZone: 'Asia/Ho_Chi_Minh',
            year: 'numeric',
            month: '2-digit',
            day: '2-digit'
        });

        const timeFormat = new Intl.DateTimeFormat('vi-VN', {
            timeZone: 'Asia/Ho_Chi_Minh',
            year: 'numeric',
            month: '2-digit',
            day: '2-digit',
            hour: '2-digit',
            minute: '2-digit',
            second: '2-digit',
            hourCycle: 'h23'
        });

        const rows = items.filter(job => {
            if (provider && String(job.providerId) !== provider) {
                return false;
            }

            if (status && status !== 'FAILED') {
                return false;
            }

            const time = job.finishedAt || job.startedAt || job.enqueuedAt;

            if (!Number.isFinite(time)) {
                return !from && !to;
            }

            const parts = Object.fromEntries(
                dateFormat.formatToParts(new Date(time))
                    .map(part => [part.type, part.value])
            );

            const date = `${parts.year}-${parts.month}-${parts.day}`;

            return (!from || date >= from) && (!to || date <= to);
        }).sort((a, b) =>
            (b.finishedAt || b.startedAt || b.enqueuedAt || 0)
            - (a.finishedAt || a.startedAt || a.enqueuedAt || 0)
        );

        panel.hidden = rows.length === 0;

        const pages = Math.max(1, Math.ceil(rows.length / 10));

        startFailurePage = Math.max(
            0,
            Math.min(startFailurePage, pages - 1)
        );

        const body = document.getElementById('sync-start-failures-body');
        body.replaceChildren();

        const visibleRows = rows.slice(
            startFailurePage * 10,
            startFailurePage * 10 + 10
        );

        for (const job of visibleRows) {
            const tr = document.createElement('tr');
            const time = job.finishedAt || job.startedAt || job.enqueuedAt;

            const reason = job.lastErrorCode
                ? job.lastErrorCode
                    + (job.lastHttpStatus ? `; HTTP ${job.lastHttpStatus}` : '')
                : 'Lượt cũ chưa lưu mã lỗi.';

            const values = [
                Number.isFinite(time)
                    ? timeFormat.format(new Date(time))
                    : '-',
                job.providerName,
                job.status === 'INTERRUPTED'
                    ? 'Bị gián đoạn'
                    : 'Thất bại',
                reason
            ];

            for (const value of values) {
                const td = document.createElement('td');
                td.textContent = String(value ?? '');
                tr.appendChild(td);
            }

            body.appendChild(tr);
        }

        document.getElementById('sync-start-failures-count').textContent =
            `${rows.length} yêu cầu; trang ${startFailurePage + 1}/${pages}`;

        document.getElementById('sync-start-failures-prev').disabled =
            startFailurePage === 0;

        document.getElementById('sync-start-failures-next').disabled =
            startFailurePage >= pages - 1;
    }

    document.getElementById('sync-start-failures-prev')
        ?.addEventListener('click', () => {
            startFailurePage--;
            renderStartFailures();
        });

    document.getElementById('sync-start-failures-next')
        ?.addEventListener('click', () => {
            startFailurePage++;
            renderStartFailures();
        });
    async function refreshQueue() {
        if (!queuePanel) return;
        if (queuePolling) { queueRefreshAgain = true; return; }
        clearTimeout(queuePollTimer);
        queuePolling = true;
        try {
            const snapshot = await request(base + '/queue');
            const { live, startFailures } = partitionSyncQueue(snapshot.items);
            renderStartFailures(startFailures);
            const tbody = document.getElementById('sync-queue-body');
            const queueLabels = {
                QUEUED: 'Đang chờ', STARTING: 'Đang khởi tạo', RUNNING: 'Đang đồng bộ',
                SUCCESS: 'Thành công', FAILED: 'Thất bại', INTERRUPTED: 'Bị gián đoạn', SKIPPED: 'Đã bỏ qua'
            };
            tbody.replaceChildren();
            const liveProviders = new Set();
            for (const job of live) {
                if (['QUEUED', 'STARTING', 'RUNNING'].includes(job.status)) liveProviders.add(String(job.providerId));
                const tr = document.createElement('tr');

                const statusText = queueLabels[job.status] || job.status;

                const errorText = job.lastErrorCode
                    ? ` (${job.lastErrorCode}${
                        job.lastHttpStatus
                            ? '; HTTP ' + job.lastHttpStatus
                            : ''
                    })`
                    : '';

                for (const value of [
                    job.providerName,
                    statusText + errorText,
                    job.position || '-'
                ]) {
                    const td = document.createElement('td');
                    td.textContent = String(value);
                    tr.appendChild(td);
                }
                tbody.appendChild(tr);
                if (job.status === 'RUNNING' && job.logId) {
                    activeId = String(job.logId); sessionStorage.setItem(key, activeId);
                    if (job.startedAt) sessionStorage.setItem(key + ':start-time', String(job.startedAt));
                    watch(activeId, job.providerName);
                }
            }
            if (!live.length) {
                const tr = document.createElement('tr'); const td = document.createElement('td');
                td.colSpan = 3; td.textContent = 'Chưa có yêu cầu trong hàng đợi.'; tr.appendChild(td); tbody.appendChild(tr);
            }
            for (const option of selection.options) {
                if (!option.value) continue;
                option.dataset.initialBusy ??= String(option.disabled);
                option.disabled = liveProviders.has(option.value) || option.dataset.initialBusy === 'true';
            }
            queueHasLive = liveProviders.size > 0;
            document.getElementById('sync-queue-error').textContent = '';
        } catch (error) {
            document.getElementById('sync-queue-error').textContent = error.message;
        } finally {
            queuePolling = false;
            if (queueRefreshAgain) { queueRefreshAgain = false; refreshQueue(); }
            else if (queueHasLive && document.visibilityState !== 'hidden') queuePollTimer = setTimeout(refreshQueue, 5000);
        }
    }
    if (queuePanel) {
        refreshQueue();
        document.getElementById('sync-queue-refresh').addEventListener('click', refreshQueue);
        document.addEventListener('visibilitychange', () => {
            if (document.visibilityState === 'hidden') clearTimeout(queuePollTimer);
            else refreshQueue();
        });
    }

    form.addEventListener('submit', async event => {
        event.preventDefault();
        if (submit.disabled) return;
        submit.disabled = true;
        document.getElementById('sync-start-error').textContent = '';

        const selectedOption = selection.selectedOptions[0];
        const selectedProviderId = selectedOption?.value || '';
        const selectedProviderName = selectedOption?.text?.replace(/ — Đang đồng bộ$/, '') || '';

        try {
            const data = new FormData(form);
            const pendingKey = key + ':request:' + selectedProviderId;
            if (queuePanel) {
                let clientKey = sessionStorage.getItem(pendingKey);
                if (!clientKey) { clientKey = crypto.randomUUID(); sessionStorage.setItem(pendingKey, clientKey); }
                data.set('requestKey', clientKey);
            }
            const log = await request(form.action, { method: 'POST', body: data });
            if (log.queueId) {
                sessionStorage.removeItem(pendingKey);
                queueHasLive = ['QUEUED', 'STARTING', 'RUNNING'].includes(log.status);
                selection.value = '';
                bootstrap.Modal.getInstance(document.getElementById('sync-start-modal'))?.hide();
                const queueNotice = document.getElementById('sync-queue-notice');
                queueNotice.textContent = log.duplicate ? (['QUEUED', 'STARTING', 'RUNNING'].includes(log.status)
                    ? 'Hãng này đã có trong hàng đợi hoặc đang chạy.' : 'Yêu cầu này đã kết thúc. Xem kết quả trong danh sách.')
                    : 'Đã tiếp nhận yêu cầu. Bạn có thể đóng trang, hệ thống sẽ tiếp tục đồng bộ.';
                queueNotice.classList.remove('d-none');
                await refreshQueue();
                return;
            }
            activeId = String(log.id);
            sessionStorage.setItem(key, activeId);
            if (selectedOption) {
                selectedOption.disabled = true;
                if (!selectedOption.text.endsWith(' — Đang đồng bộ')) {
                    selectedOption.text = `${selectedProviderName} — Đang đồng bộ`;
                }
            }
            selection.value = '';
            bootstrap.Modal.getInstance(document.getElementById('sync-start-modal')).hide();

            ensureProcessingRow({
                id: activeId,
                providerId: selectedProviderId,
                providerName: selectedProviderName,
                createdAt: null,
                summary: 'Đang đồng bộ…'
            });
            // Hiển thị ngay hộp thông báo 2 dòng & bắt đầu đếm giây
            showSyncing(selectedProviderName, 'Đã gửi yêu cầu đồng bộ. Đang khởi tạo và thu thập dữ liệu...');
            watch(activeId, selectedProviderName);
        } catch (error) {
            document.getElementById('sync-start-error').textContent = error.message;
        } finally {
            submit.disabled = false;
        }
    });

    // Xem chi tiết nhật ký trong Modal (delegated để hỗ trợ cả dòng mới thêm động)
    (document.getElementById('sync-content') || document).addEventListener('click', async event => {
        const button = event.target.closest('[data-log-detail]');
        if (!button) return;
        const summary = document.getElementById('sync-detail-summary');
        const body = document.getElementById('sync-detail-body');
        summary.textContent = 'Đang tải…'; body.textContent = '';
        bootstrap.Modal.getOrCreateInstance(document.getElementById('sync-detail-modal')).show();
        try {
            const log = await request(base + '/' + button.dataset.logDetail);
            summary.textContent = log.providerName + ' · ' + labels[log.status] + ' · ' + log.summary;
            body.textContent = log.detail || 'Chưa có thông điệp.';
        } catch (error) { summary.textContent = error.message; }
    });

    // Bộ lọc ngày
    document.getElementById('sync-filter').addEventListener('submit', event => {
        const from = document.getElementById('from-date');
        const to = document.getElementById('to-date');
        to.setCustomValidity(from.value && to.value && from.value > to.value ? 'Ngày kết thúc phải từ ngày bắt đầu trở đi.' : '');
        if (!to.checkValidity()) { event.preventDefault(); to.reportValidity(); }
    });
    document.getElementById('to-date').addEventListener('input', event => event.target.setCustomValidity(''));
    document.getElementById('from-date').addEventListener('input', () => document.getElementById('to-date').setCustomValidity(''));
}

// Tự động chạy ngay cả khi DOM đã sẵn sàng
if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', initSyncHistory);
} else {
    initSyncHistory();
}