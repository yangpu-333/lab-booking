'use strict';
const app = document.querySelector('#app');
const dialog = document.querySelector('#dialog');
const content = document.querySelector('#dialog-content');
const feedback = document.querySelector('#feedback');
const state = { user: null, options: {}, page: 'home', authTab: 'login', catalog: { page: 1, size: 10 }, audit: { page: 1, size: 15 }, stats: {}, compare: new Set(), dataset: 'instrument', rows: [], bookingFilter: '', metric: 'usage_minutes' };
let viewVersion = 0;
let noticeTimer;
const roles = { USER: '预约用户', MANAGER: '实验室管理员', ADMIN: '系统管理员', AUDITOR: '审计员' };
const statuses = { PENDING: '待审核', APPROVED: '已通过', REJECTED: '已驳回', COMPLETED: '已完成', CANCELLED: '已取消', CANCELED: '已取消', ACTIVE: '已启用', CLOSED: '已关闭', OPEN: '维修中', SCHEDULED: '已安排', DONE: '已完成', OK: '成功', DENIED: '拒绝', ERROR: '失败' };
const pages = {
    home: ['工作台', '⌂'], catalog: ['仪器目录', '▦'], bookings: ['预约记录', '◷'], stats: ['统计分析', '▥'],
    maintenance: ['维保工单', '◇', ['ADMIN', 'MANAGER', 'AUDITOR']], data: ['基础数据', '▤', ['ADMIN', 'MANAGER']], exchange: ['目录采集与审核', '⇄', ['ADMIN']],
    users: ['账号与角色', '♙', ['ADMIN']], audit: ['审计日志', '≡', ['ADMIN', 'AUDITOR']]
};
const kinds = { campus: '校区', lab: '实验室', category: '仪器类别', model: '仪器型号', instrument: '仪器', slot: '开放时段' };
const kindFields = { campus: ['name'], lab: ['name', 'campus_id'], category: ['name'], model: ['brand', 'model_name', 'category_id'], instrument: ['name', 'asset_code', 'model_id', 'lab_id', 'description'], slot: ['instrument_id', 'starts_at', 'ends_at'] };
const labels = { name: '名称', campus_id: '校区', lab_id: '实验室', model_id: '型号', category_id: '类别', instrument_id: '仪器', brand: '品牌', model_name: '型号名称', asset_code: '资产编号', description: '仪器说明', starts_at: '开始时间', ends_at: '结束时间', usage_minutes: '使用机时', maintenance_minutes: '计划维修时长', booking_count: '预约数', approval_rate: '审批通过率' };
const escapeHtml = value => String(value ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const e = escapeHtml;
const uiTime = t => t ? String(t).replace('T', ' ').slice(0, 16) : '—';
const inputTime = t => t ? String(t).replace(' ', 'T').slice(0, 16) : '';
const hours = minutes => (Number(minutes || 0) / 60).toLocaleString('zh-CN', { maximumFractionDigits: 2 });
const has = (...allowed) => allowed.includes(state.user?.role);
const badge = value => '<span class="badge ' + (['PENDING', 'OPEN', 'SCHEDULED'].includes(value) ? 'warm' : ['APPROVED', 'COMPLETED', 'ACTIVE', 'OK', 'CLOSED', 'DONE'].includes(value) ? 'ok' : ['REJECTED', 'ERROR', 'DENIED'].includes(value) ? 'bad' : '') + '">' + e(statuses[value] ?? value) + '</span>';
const btn = (action, label, attrs = '', classes = '') => '<button type="button" class="' + classes + '" data-action="' + action + '" ' + attrs + '>' + e(label) + '</button>';
const idAttr = id => 'data-id="' + e(id) + '"';
const brand = () => '<div class="brand"><span class="brand-mark" aria-hidden="true"><i></i><i></i><i></i></span><span>仪器共享<small>实验室工作台</small></span></div>';
const field = (label, element) => '<label class="field">' + e(label) + element + '</label>';
const inp = (name, val = '', type = 'text', attrs = '') => '<input name="' + name + '" type="' + type + '" value="' + e(val) + '" ' + attrs + '>';
const opt = (v, t, sel = '') => '<option value="' + e(v) + '"' + (String(sel) === String(v) ? ' selected' : '') + '>' + e(t) + '</option>';
const select = (name, options, val = '', blank = '全部', required = false) => '<select name="' + name + '"' + (required ? ' required' : '') + '>' + (blank === null ? '' : opt('', blank, val)) + options.map(([v, t]) => opt(v, t, val)).join('') + '</select>';
const listOpts = (name, k = 'name') => (state.options[name] || []).map(x => [x.id, x[k]]);
const panel = (title, body, action = '') => '<section class="panel"><div class="panel-head"><h2>' + e(title) + '</h2>' + action + '</div>' + body + '</section>';
const errBox = '<div class="error" role="alert" data-error></div>';
const empty = msg => '<div class="empty">' + e(msg) + '</div>';
const table = (headers, rows, msg = '当前没有记录') => rows.length ? '<div class="table-box"><table><thead><tr>' + headers.map(x => '<th scope="col">' + e(x) + '</th>').join('') + '</tr></thead><tbody>' + rows.map(r => '<tr>' + r.map(x => '<td>' + x + '</td>').join('') + '</tr>').join('') + '</tbody></table></div>' : empty(msg);
const attrAction = (act, id, title, cls = 'small') => btn(act, title, idAttr(id), cls);
const canView = page => Boolean(pages[page]) && (!pages[page][2] || has(...pages[page][2]));
const hint = s => '<p class="hint">' + e(s) + '</p>';
const roleName = r => roles[r] || r;
function inform(message) {
    clearTimeout(noticeTimer);
    feedback.textContent = message;
    noticeTimer = setTimeout(() => { feedback.textContent = ''; }, 4500);
}
async function api(action, params = {}, method = 'GET') {
    const qs = new URLSearchParams(Object.entries(params).filter(([, v]) => v !== undefined && v !== null && v !== ''));
    const isPost = method === 'POST';
    const response = await fetch('/api/' + action + (!isPost && qs.size ? '?' + qs : ''), { method, credentials: 'same-origin', headers: isPost ? { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' } : {}, body: isPost ? qs : undefined });
    let payload;
    try {
        payload = await response.json();
    }
    catch {
        throw Error('服务未返回有效数据，请检查服务是否运行。');
    }
    if (!response.ok || !payload.ok) {
        if (response.status === 401 && state.user) {
            state.user = null;
            state.compare.clear();
            closeDialog();
            renderAuth();
        }
        throw Error(payload.error || '请求失败，请重试。');
    }
    return payload.data;
}
const post = (a, p) => api(a, p, 'POST');
async function download(action, params, filename) {
    const qs = new URLSearchParams(Object.entries(params).filter(([, v]) => v !== '' && v != null));
    const res = await fetch('/api/' + action + '?' + qs, { credentials: 'same-origin' });
    if (!res.ok || (res.headers.get('content-type') || '').includes('application/json')) {
        const payload = await res.json().catch(() => ({}));
        throw Error(payload.error || '导出失败');
    }
    const url = URL.createObjectURL(await res.blob());
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1500);
}
function openDialog(title, body) {
    content.innerHTML = '<div class="panel-head"><h2 id="dialog-title">' + e(title) + '</h2>' + btn('close', '×', 'aria-label="关闭对话框"', 'close') + '</div>' + body;
    if (!dialog.open)
        dialog.showModal();
}
function closeDialog() { if (dialog.open)
    dialog.close(); }
function form(id, body, submit = '保存', cancel = true) {
    return '<form class="stack" data-form="' + id + '">' + body + errBox + '<div class="dialog-actions">' + (cancel ? btn('close', '取消') : '') + '<button class="primary">' + e(submit) + '</button></div></form>';
}
function authShell(body) {
    return '<main id="main" class="auth"><div class="auth-wrap"><section class="auth-intro"><div class="brand"><span class="brand-mark" aria-hidden="true"><i></i><i></i><i></i></span>高校实验室</div><div><h1>共享仪器<br>预约工作台</h1><p>查看实验室开放时段，在线申请仪器，跟踪审批与使用记录。</p></div><div class="workflow">仪器目录　→　预约申请　→　实验室审批　→　使用登记</div></section><section class="auth-body">' + body + '</section></div></main>';
}
function renderAuth() {
    ++viewVersion;
    const reg = state.authTab === 'register';
    const fields = field('用户名', inp('username', '', 'text', 'required autocomplete="username" maxlength="64"')) +
        (reg ? field('显示姓名', inp('display_name', '', 'text', 'required maxlength="60"')) + field('所属实验室', select('lab_id', listOpts('labs'), '', '请选择实验室', true)) : '') +
        field('密码', inp('password', '', 'password', 'required autocomplete="' + (reg ? 'new-password' : 'current-password') + '" ' + (reg ? 'minlength="8"' : ' ')));
    app.innerHTML = authShell('<div class="tabs">' + btn('auth-login', '登录', 'aria-pressed="' + !reg + '"', reg ? '' : 'selected') + btn('auth-register', '注册', 'aria-pressed="' + reg + '"', reg ? 'selected' : '') + '</div><h2>' + (reg ? '申请账号' : '登录工作台') + '</h2>' +
        '<form class="stack" data-form="' + (reg ? 'register' : 'login') + '">' + fields + (reg ? hint('用户名为 3–48 位字母、数字、点、下划线或短横线，密码为 8–128 位。账号审核通过后即可登录。') : '') + errBox + '<button class="primary">' + (reg ? '提交注册申请' : '登录') + '</button></form>');
}
function navButton(key) {
    const [name, icon] = pages[key];
    return '<button type="button" data-action="nav" data-key="' + key + '" ' + (key === state.page ? 'aria-current="page"' : '') + '><span class="nav-icon" aria-hidden="true">' + icon + '</span>' + e(name) + '</button>';
}
function frame() {
    const groups = [['工作空间', ['home', 'catalog', 'bookings', 'stats']], ['管理', ['maintenance', 'data', 'exchange', 'users', 'audit']]];
    const nav = groups.map(([g, keys]) => { const visible = keys.filter(canView); return visible.length ? '<div class="nav-label">' + g + '</div>' + visible.map(navButton).join('') : ''; }).join('');
    const today = new Date().toLocaleDateString('zh-CN', { year: 'numeric', month: 'long', day: 'numeric', weekday: 'short' });
    app.innerHTML = '<div class="layout"><aside class="sidebar">' + brand() + '<nav class="nav" aria-label="系统功能">' + nav + '</nav><div class="profile"><div class="profile-name">' + e(state.user.display_name) + '</div><div class="row"><span class="badge">' + e(roleName(state.user.role)) + '</span>' + btn('logout', '退出', '', 'link small') + '</div></div></aside><div class="workspace"><header class="topbar"><div class="row">' + btn('menu', '菜单', 'aria-expanded="false"', 'mobile-menu small') + '<span>实验室工作台　/　' + e(pages[state.page][0]) + '</span></div><time>' + e(today) + '</time></header><main id="main" class="content"><p aria-busy="true">正在读取数据…</p></main></div></div>';
}
function navigate(page) {
    if (!canView(page))
        page = 'home';
    if (location.hash !== '#' + page) {
        location.hash = page;
    }
    else
        renderPage();
}
function heading(title, subtitle = '', actions = '') {
    return '<header class="page-head"><div><h1>' + e(title) + '</h1>' + (subtitle ? '<p>' + e(subtitle) + '</p>' : '') + '</div><div class="row">' + actions + '</div></header>';
}
async function renderPage() {
    if (!state.user) {
        renderAuth();
        return;
    }
    closeDialog();
    const requested = location.hash.substring(1);
    state.page = canView(requested) ? requested : 'home';
    const version = ++viewVersion;
    frame();
    try {
        const html = await ({ home, catalog, bookings, stats, maintenance, data: datasets, exchange, users, audit }[state.page])();
        if (version === viewVersion)
            document.querySelector('#main').innerHTML = html;
    }
    catch (error) {
        if (version === viewVersion && state.user)
            document.querySelector('#main').innerHTML = heading(pages[state.page][0]) + '<div class="error" role="alert">' + e(error.message) + '</div><div>' + btn('refresh', '重新加载') + '</div>';
    }
}
function metricCard(label, value, unit) {
    return '<article class="panel metric"><div class="hint">' + e(label) + '</div><strong class="value">' + e(value) + '<small>' + e(unit) + '</small></strong></article>';
}
function bookingCols(row, withActions = true) {
    const actions = [];
    if (withActions && row.status === 'PENDING' && has('MANAGER', 'ADMIN'))
        actions.push(attrAction('review', row.id, '审批'));
    if (withActions && ['PENDING', 'APPROVED'].includes(row.status) && new Date(inputTime(row.starts_at)) > new Date() && (row.user_id == state.user.id || has('MANAGER', 'ADMIN')))
        actions.push(attrAction('cancel', row.id, '撤回', 'small danger'));
    if (withActions && row.status === 'APPROVED' && has('MANAGER', 'ADMIN') && new Date(inputTime(row.starts_at)) <= new Date())
        actions.push(attrAction('complete', row.id, '登记使用'));
    const cols = ['<strong>' + e(row.instrument_name) + '</strong><div class="meta">' + e(row.asset_code) + '</div>', e(row.display_name), e(uiTime(row.starts_at)) + '<div class="meta">至 ' + e(uiTime(row.ends_at)) + '</div>', badge(row.status)];
    if (withActions)
        cols.push(e(row.purpose) + (row.review_note ? '<div class="meta">审批意见 · ' + e(row.review_note) + '</div>' : ''), actions.join(' ') || '—');
    return cols;
}
async function home() {
    const [result, inventory] = await Promise.all([api('bookings'), api('catalog', { page: 1, size: 1 })]);
    const pending = result.filter(x => x.status === 'PENDING').length;
    const approved = result.filter(x => x.status === 'APPROVED').length;
    return heading('工作台', '欢迎回来，' + state.user.display_name + '。') +
        '<section class="feature"><div><h2>查找下一次可约时段</h2><p>按实验室、设备类别或日期筛选，查看仪器详情与开放时段。</p></div>' + btn('nav', '浏览仪器目录', 'data-key="catalog"') + '</section>' +
        '<div class="metrics">' + metricCard('目录仪器', inventory.total, '台') + metricCard('可见预约记录', result.length, '条') + metricCard('待审批预约', pending, '条') + metricCard('已通过待登记', approved, '条') + '</div>' +
        panel('近期预约', table(['仪器', '申请人', '预约时段', '状态'], result.slice(0, 5).map(x => bookingCols(x, false)), '暂无可见预约记录'), btn('nav', '查看全部', 'data-key="bookings"', 'link'));
}
function paginate(scope, result) {
    const pages = Math.max(1, Math.ceil(result.total / result.size));
    const current = result.page;
    return '<form class="pager" data-form="page" data-scope="' + scope + '"><span>共 ' + e(result.total) + ' 条 · 第 ' + e(current) + ' / ' + pages + ' 页</span>' +
        btn('page', '上一页', 'data-scope="' + scope + '" data-page="' + (current - 1) + '" ' + (current <= 1 ? 'disabled' : ''), 'small') +
        btn('page', '下一页', 'data-scope="' + scope + '" data-page="' + (current + 1) + '" ' + (current >= pages ? 'disabled' : ''), 'small') +
        '<label>跳至 ' + inp('page', current, 'number', 'required min="1" max="' + pages + '" aria-label="目标页码"') + '</label><button class="small">跳转</button></form>';
}
async function catalog() {
    const q = state.catalog;
    const result = await api('catalog', q);
    const rows = result.items.map(x => ['<input type="checkbox" data-compare="' + e(x.id) + '" aria-label="比较 ' + e(x.name) + '" ' + (state.compare.has(String(x.id)) ? 'checked' : '') + '>',
        '<strong>' + e(x.name) + '</strong><div class="meta">' + e(x.asset_code) + '</div>', e(x.category_name), e(x.brand) + ' ' + e(x.model_name), e(x.lab_name) + '<div class="meta">' + e(x.campus_name) + '</div>', attrAction('detail', x.id, '详情与时段')]);
    const filters = field('关键词', inp('q', q.q, 'search', 'placeholder="名称、型号或资产编号"')) + field('校区', select('campus_id', listOpts('campuses'), q.campus_id)) + field('实验室', select('lab_id', listOpts('labs'), q.lab_id)) + field('类别', select('category_id', listOpts('categories'), q.category_id)) + field('可约日期', inp('day', q.day, 'date')) + field('排序字段', select('sort', [['name', '仪器名称'], ['asset_code', '资产编号'], ['lab_name', '实验室']], q.sort || 'name', null)) + field('顺序', select('dir', [['asc', '升序'], ['desc', '降序']], q.dir || 'asc', null));
    return heading('仪器目录', '选择仪器查看开放时段；勾选两台或三台可并排比较。', btn('xml-out', '导出目录 XML')) +
        panel('目录查询', '<form class="filters" data-form="catalog">' + filters + '<div class="row"><button class="primary">查询</button>' + btn('catalog-reset', '重置') + '</div></form>' +
            table(['比较', '仪器', '类别', '品牌与型号', '位置', '操作'], rows, '没有符合条件的仪器') + paginate('catalog', result), btn('compare', '比较所选（' + state.compare.size + '）', 'id="compare-btn" ' + (state.compare.size < 2 ? 'disabled' : ''), 'small'));
}
function details(entries) {
    return '<dl class="detail-list">' + entries.map(([a, b]) => '<dt>' + e(a) + '</dt><dd>' + e(b ?? '—') + '</dd>').join('') + '</dl>';
}
async function showDetail(id) {
    const x = await api('detail', { id });
    const slots = (x.slots || []).filter(s => !state.catalog.day || String(s.starts_at).slice(0, 10) === state.catalog.day);
    let body = details([['资产编号', x.asset_code], ['位置', x.campus_name + ' / ' + x.lab_name], ['类别', x.category_name], ['型号', [x.brand, x.model_name].filter(Boolean).join(' ')], ['说明', x.description || '—'], ['累计使用', hours(x.usage_minutes) + ' 小时'], ['预约 / 维保', x.booking_count + ' 条 / ' + x.maintenance_count + ' 单']]);
    body += '<h3>开放时段 ' + e(state.catalog.day || '') + '</h3>';
    if (!slots.length)
        body += empty('当前范围没有可预约时段');
    else if (!has('USER'))
        body += table(['开始', '结束'], slots.map(s => [e(uiTime(s.starts_at)), e(uiTime(s.ends_at))]));
    else
        body += form('book', field('预约时段', select('slot_id', slots.map(s => [s.id, uiTime(s.starts_at) + ' 至 ' + uiTime(s.ends_at)]), '', '请选择', true)) + field('使用目的', '<textarea name="purpose" required maxlength="300" placeholder="请说明实验内容与使用目的"></textarea>'), '提交预约');
    openDialog(x.name, body);
}
async function compare() {
    const list = await Promise.all([...state.compare].map(id => api('detail', { id })));
    const rows = [
        ['校区 / 实验室', x => x.campus_name + ' / ' + x.lab_name], ['类别', x => x.category_name], ['品牌 / 型号', x => [x.brand, x.model_name].join(' ')], ['开放时段', x => x.slots?.length + ' 个'], ['最近可约', x => uiTime(x.slots?.[0]?.starts_at)], ['使用机时', x => hours(x.usage_minutes) + ' 小时'], ['预约记录', x => x.booking_count + ' 条'], ['维保记录', x => x.maintenance_count + ' 单']
    ].map(([name, fn]) => [e(name), ...list.map(x => e(fn(x)))]);
    openDialog('仪器对比', table(['指标', ...list.map(x => x.name)], rows) + '<div>' + btn('clear-compare', '清除比较选择', '', 'small') + '</div>');
}
async function bookings() {
    state.rows = await api('bookings');
    const filters = state.bookingFilter;
    return heading('预约记录', has('USER') ? '查看个人预约进度与审批意见。' : has('MANAGER') ? '查看本实验室的申请，处理审批与使用登记。' : '查看当前权限范围内的预约。') +
        panel('预约列表', table(['仪器', '申请人', '时段', '状态', '使用目的 / 审批意见', '操作'], state.rows.filter(x => !filters || x.status === filters).map(x => bookingCols(x)), '当前状态下暂无预约'), '<label class="field">' + select('bookingFilter', [['PENDING', '待审核'], ['APPROVED', '已通过'], ['REJECTED', '已驳回'], ['COMPLETED', '已完成'], ['CANCELLED', '已取消']], filters, '全部状态') + '</label>');
}
async function maintenance() {
    const rows = await api('maintenance');
    state.rows = rows;
    return heading('维保工单', '申请维修后，对应仪器在维修窗口内停止接受预约。', has('ADMIN', 'MANAGER') ? btn('new-maintenance', '新建工单', '', 'primary') : '') +
        panel('工单记录', table(['仪器', '维修窗口', '原因', '负责人', '状态', '操作'], rows.map(x => [e(x.instrument_name), e(uiTime(x.starts_at)) + '<div class="meta">至 ' + e(uiTime(x.ends_at)) + '</div>', e(x.reason), e(x.assignee_name), badge(x.status), has('MANAGER', 'ADMIN') && !['CLOSED', 'COMPLETED', 'DONE'].includes(x.status) ? attrAction('close-maintenance', x.id, '关闭工单') : '—'])));
}
async function instrumentsForManager() {
    const items = await api('dataset', { kind: 'instrument' });
    return items.map(x => [x.id, x.asset_code + ' · ' + x.name]);
}
async function datasets() {
    const kind = state.dataset, legal = has('ADMIN') ? Object.keys(kinds) : ['instrument', 'slot'];
    if (!legal.includes(kind)) {
        state.dataset = 'instrument';
        return datasets();
    }
    const rows = await api('dataset', { kind });
    state.rows = rows;
    const lookups = {
        campus_id: new Map(listOpts('campuses')), lab_id: new Map(listOpts('labs')), category_id: new Map(listOpts('categories')),
        model_id: new Map((state.options.models || []).map(x => [x.id, x.brand + ' ' + x.model_name])),
        instrument_id: new Map(kind === 'slot' ? await instrumentsForManager() : [])
    };
    function viewVal(r, f) {
        if (lookups[f])
            return lookups[f].get(r[f]) || r[f];
        if (['starts_at', 'ends_at'].includes(f))
            return uiTime(r[f]);
        return r[f];
    }
    return heading('基础数据', '维护仪器、归属与开放时段。已有业务引用的数据受完整性约束保护。') +
        panel('数据维护', '<div class="row" style="margin-bottom:15px">' + legal.map(k => btn('dataset', kinds[k], 'data-kind="' + k + '" aria-pressed="' + (k === kind) + '"', k === kind ? 'primary small' : 'small')).join('') + '</div>' +
            table([...kindFields[kind].map(f => labels[f]), '操作'], rows.map(r => [...kindFields[kind].map(f => e(viewVal(r, f))), '<div class="row">' + attrAction('edit-data', r.id, '编辑') + attrAction('remove-data', r.id, '删除', 'small danger') + '</div>'])), btn('new-data', '添加' + kinds[kind], '', 'primary small'));
}
async function dataDialog(id) {
    const kind = state.dataset;
    const r = id ? state.rows.find(x => String(x.id) === String(id)) || {} : {};
    const all = {
        campus_id: listOpts('campuses'), lab_id: has('MANAGER') ? listOpts('labs').filter(([i]) => i == state.user.lab_id) : listOpts('labs'),
        category_id: listOpts('categories'), model_id: (state.options.models || []).map(x => [x.id, x.brand + ' · ' + x.model_name]),
        instrument_id: kind === 'slot' ? await instrumentsForManager() : []
    };
    const html = kindFields[kind].map(f => {
        if (all[f])
            return field(labels[f], select(f, all[f], r[f] ?? (has('MANAGER') && f === 'lab_id' ? state.user.lab_id : ''), '请选择', true));
        if (f.endsWith('_at'))
            return field(labels[f], inp(f, inputTime(r[f]), 'datetime-local', 'required'));
        if (f === 'description')
            return field(labels[f], '<textarea name="description" maxlength="1000">' + e(r.description) + '</textarea>');
        return field(labels[f], inp(f, r[f], 'text', 'required maxlength="160"'));
    }).join('');
    openDialog((id ? '编辑' : '添加') + kinds[kind], form('save', inp('kind', kind, 'hidden') + (id ? inp('id', id, 'hidden') : '') + html));
}
async function exchange() {
    const list = await api('candidates');
    state.rows = list;
    const publish = list.map(row => [e(row.name), e(row.brand), e(row.model_name), row.source_url ? safeLink(row.source_url) : 'XML 导入', badge(row.status), row.status === 'PENDING' ? attrAction('candidate', row.id, '审核') : '—']);
    return heading('目录采集与审核', '在线采集与 XML 导入的数据先进入待审目录。审核通过后发布为正式仪器。') +
        '<div class="two">' + panel('采集公开仪器目录', '<div class="stack">' + hint('从配置的公开仪器清单解析设备、型号和厂家，保留来源并检查重复。演示时也可读取随项目保存的网页样本。') + '<div class="row">' + btn('sync', '在线采集', 'data-mode="live"', 'primary') + btn('sync', '读取网页样本', 'data-mode="snapshot"') + '</div></div>') +
        panel('XML 文件', '<form class="stack" data-form="xml">' + field('选择目录 XML 文件', '<input name="xmlfile" type="file" accept=".xml,text/xml,application/xml" required>') + errBox + '<div class="row"><button class="primary">导入待审区</button>' + btn('xml-out', '导出正式目录') + '</div></form>') + '</div>' +
        panel('候选目录', table(['名称', '品牌', '型号', '来源', '状态', '操作'], publish));
}
function safeLink(raw) {
    try {
        const u = new URL(raw);
        if (['http:', 'https:'].includes(u.protocol))
            return '<a href="' + e(u.href) + '" rel="noreferrer noopener" target="_blank">' + e(u.host) + '</a>';
    }
    catch { }
    return e(raw);
}
async function users() {
    const rows = await api('users');
    state.rows = rows;
    return heading('账号与角色', '审核新用户申请，维护账号状态和访问权限。') +
        panel('账号列表', table(['用户名', '姓名', '实验室', '角色', '状态', '操作'], rows.map(r => [e(r.username), e(r.display_name), e(r.lab_name), e(roleName(r.role)), badge(r.status), attrAction('user-dialog', r.id, r.status === 'PENDING' ? '审核申请' : '调整权限')])));
}
async function audit() {
    const q = state.audit, data = await api('audit', q);
    const filters = field('操作人', inp('actor', q.actor, 'search', 'placeholder="用户名"')) + field('动作', inp('action', q.action, 'search', 'placeholder="动作名称"')) + field('结果', select('result', [['OK', '成功'], ['DENIED', '拒绝'], ['ERROR', '失败']], q.result)) + field('开始日期', inp('from', q.from, 'date')) + field('结束日期', inp('to', q.to, 'date'));
    const rows = data.items.map(r => [e(uiTime(r.occurred_at)), e(r.username || '访客'), e(r.action), e(r.target), badge(r.result), e(r.detail)]);
    return heading('审计日志', '查询用户访问和数据变更，按操作与结果统计次数。') +
        panel('日志查询', '<form class="filters" data-form="audit">' + filters + '<div class="row"><button class="primary">查询</button>' + btn('audit-reset', '重置') + '</div></form>' +
            table(['时间', '操作人', '动作', '目标', '结果', '详情'], rows) + paginate('audit', data)) +
        panel('按动作与结果统计', table(['动作', '结果', '次数'], (data.summary || []).map(r => [e(r.action), badge(r.result), e(r.count)])));
}
function metricText(row, key) {
    const n = Number(row?.[key] || 0);
    if (key.endsWith('_minutes'))
        return hours(n) + ' 小时';
    if (key === 'approval_rate')
        return n.toLocaleString('zh-CN', { maximumFractionDigits: 2 }) + '%';
    return n.toLocaleString('zh-CN') + ' 条';
}
function chart(groups, key, drill = '') {
    if (!groups.length)
        return empty('当前范围无统计结果');
    const max = Math.max(1, ...groups.map(r => Number(r[key] || 0)));
    return '<div class="chart">' + groups.map(r => {
        const val = Number(r[key] || 0), width = Math.min(100, Math.max(0, val / max * 100));
        const tag = drill ? 'button' : 'div';
        return '<' + tag + ' class="bar" ' + (drill ? 'type="button" data-action="drill" data-level="' + drill + '" ' + idAttr(r.id) + ' title="查看下级统计"' : '') + '><span>' + e(r.name) + '</span><span class="bar-track" aria-hidden="true"><span style="width:' + width + '%" class="bar-fill"></span></span><strong class="bar-value">' + e(metricText(r, key)) + '</strong></' + tag + '>';
    }).join('') + '</div>';
}
async function stats() {
    const q = state.stats, s = await api('stats', q), summary = s.summary || {};
    const end = q.to, start = q.from;
    const scopeParts = ['全部校区', state.options.campuses?.find(a => a.id == q.campus_id)?.name, state.options.labs?.find(a => a.id == q.lab_id)?.name, q.instrument_id ? s.records?.[0]?.instrument_name : null].filter(Boolean);
    const byLevel = { campus: '按校区', lab: '按实验室', instrument: '按仪器' };
    const labs = (state.options.labs || []).filter(x => !q.campus_id || x.campus_id == q.campus_id);
    const filters = field('校区', select('campus_id', listOpts('campuses'), q.campus_id)) + field('实验室', select('lab_id', labs.map(x => [x.id, x.name]), q.lab_id)) + field('类别', select('category_id', listOpts('categories'), q.category_id)) + field('开始日期', inp('from', start, 'date')) + field('结束日期', inp('to', end, 'date'));
    const metricChoices = Object.entries(labels).filter(([k]) => ['usage_minutes', 'booking_count', 'maintenance_minutes', 'approval_rate'].includes(k));
    const drill = q.instrument_id ? '' : s.level;
    return heading('统计分析', '按业务范围汇总预约、实际使用机时与计划维修时长。', btn('word', '导出 Word 报表', '', 'primary')) +
        panel('统计范围', '<form class="filters" data-form="stats">' + filters + '<div class="row"><button class="primary">应用</button>' + btn('stats-reset', '重置') + '</div></form><div class="row"><span class="hint">' + e(scopeParts.join('　/　')) + '</span>' + (q.campus_id || q.lab_id || q.instrument_id ? btn('drill-up', '返回上一级', '', 'link small') : '') + '</div>') +
        '<div class="metrics">' + metricCard('预约数', summary.booking_count || 0, '条') + metricCard('审批通过率', Number(summary.approval_rate || 0).toLocaleString('zh-CN', { maximumFractionDigits: 2 }), '%') + metricCard('实际使用机时', hours(summary.usage_minutes), '小时') + metricCard('计划维修时长', hours(summary.maintenance_minutes), '小时') + '</div>' +
        panel((byLevel[s.level] || '分组') + '统计', chart(s.groups || [], state.metric, drill) + (drill ? hint('点击数据行查看下一级。') : ''), field('图表指标', select('metric', metricChoices, state.metric, null))) +
        '<div class="two">' + panel('按月份统计', chart(s.months || [], state.metric)) + panel('按类别统计', chart(s.categories || [], state.metric)) + '</div>' +
        panel('仪器关联明细', table(['仪器', '资产编号', '预约数', '使用机时', '计划维修时长', '关联记录'], (s.records || []).map(r => [e(r.instrument_name), e(r.asset_code), e(r.booking_count), e(hours(r.usage_minutes)) + ' 小时', e(hours(r.maintenance_minutes)) + ' 小时', attrAction('linked-records', r.id, '查看记录')])));
}
async function relatedRecords(id) {
    const [instrument, bookings, maintenance] = await Promise.all([
        api('detail', { id }), api('bookings'),
        has('MANAGER', 'AUDITOR', 'ADMIN') ? api('maintenance') : Promise.resolve([])
    ]);
    const from = state.stats.from || '';
    const to = state.stats.to || '9999-12-31';
    const intersects = (start, end) => start && end && String(start).slice(0, 10) <= to && String(end).slice(0, 10) >= from;
    const selected = bookings.filter(row => row.instrument_id == id && (intersects(row.starts_at, row.starts_at) || intersects(row.used_from, row.used_to)));
    const work = maintenance.filter(row => row.instrument_id == id && intersects(row.starts_at, row.ends_at));
    let body = details([['资产编号', instrument.asset_code], ['实验室', instrument.campus_name + ' / ' + instrument.lab_name], ['统计区间', (from || '最早记录') + ' 至 ' + (state.stats.to || '全部日期')]]);
    body += '<h3>可见预约与使用记录</h3>' + table(['申请人', '目的', '状态', '预约开始', '实际使用'], selected.map(row => [e(row.display_name), e(row.purpose), badge(row.status), e(uiTime(row.starts_at)), row.used_from ? e(uiTime(row.used_from)) + ' 至 ' + e(uiTime(row.used_to)) : '—']));
    if (has('MANAGER', 'AUDITOR', 'ADMIN'))
        body += '<h3>可见维保工单</h3>' + table(['原因', '状态', '开始', '结束'], work.map(row => [e(row.reason), badge(row.status), e(uiTime(row.starts_at)), e(uiTime(row.ends_at))]));
    openDialog(instrument.name + ' · 关联记录', body);
}
function reviewDialog(id) {
    const r = currentRow(id);
    openDialog('预约审批', form('review', inp('booking_id', id, 'hidden') +
        details([['仪器', r.instrument_name], ['申请人', r.display_name], ['时段', uiTime(r.starts_at) + ' 至 ' + uiTime(r.ends_at)], ['使用目的', r.purpose]]) +
        field('审批决定', select('decision', [['APPROVED', '通过'], ['REJECTED', '驳回']], '', '请选择', true)) +
        field('审批意见', '<textarea name="note" maxlength="300" required></textarea>'), '提交审批'));
}
function currentRow(id) { const r = state.rows.find(x => String(x.id) === String(id)); if (!r)
    throw Error('记录已更新，请刷新。'); return r; }
function confirmDialog(title, copy, action, params) {
    openDialog(title, form('confirm', hint(copy) + inp('_action', action, 'hidden') + Object.entries(params).map(([k, v]) => inp(k, v, 'hidden')).join(''), '确认'));
}
function completionDialog(id) {
    const r = currentRow(id);
    openDialog('登记实际使用', form('complete', inp('booking_id', id, 'hidden') + '<p>' + e(r.instrument_name) + ' · ' + e(r.display_name) + '</p>' +
        field('实际开始时间', inp('started_at', inputTime(r.starts_at), 'datetime-local', 'required')) +
        field('实际结束时间', inp('ended_at', inputTime(r.ends_at), 'datetime-local', 'required')), '完成登记'));
}
function candidateDialog(id) {
    const r = currentRow(id);
    openDialog('审核候选仪器', form('candidate', inp('id', id, 'hidden') + details([['名称', r.name], ['品牌', r.brand], ['型号', r.model_name]]) +
        field('审核决定', select('decision', [['APPROVED', '通过并发布'], ['REJECTED', '驳回']], 'APPROVED', null, true)) +
        '<div id="publish-fields" class="grid-fields">' + field('发布到实验室', select('labId', listOpts('labs'), '', '请选择', true)) + field('仪器类别', select('categoryId', listOpts('categories'), '', '请选择', true)) + '</div>', '提交审核'));
}
function userDialog(id) {
    const r = currentRow(id);
    openDialog('账号审核与角色', form('user-review', inp('id', id, 'hidden') + details([['用户名', r.username], ['姓名', r.display_name], ['实验室', r.lab_name]]) +
        field('账号状态', select('status', [['ACTIVE', '启用'], ['REJECTED', '驳回 / 停用']], r.status === 'REJECTED' ? 'REJECTED' : 'ACTIVE', null)) +
        field('角色', select('role', Object.entries(roles), r.role || 'USER', null)), '保存设置'));
}
function reset(name) {
    if (name === 'catalog')
        state.catalog = { page: 1, size: 10 };
    if (name === 'audit')
        state.audit = { page: 1, size: 15 };
    if (name === 'stats')
        state.stats = {};
    return renderPage();
}
async function clickAction(b) {
    const a = b.dataset.action, id = b.dataset.id;
    switch (a) {
        case 'close': return closeDialog();
        case 'auth-login':
        case 'auth-register':
            state.authTab = a === 'auth-login' ? 'login' : 'register';
            return renderAuth();
        case 'nav': return navigate(b.dataset.key);
        case 'refresh': return renderPage();
        case 'menu': {
            const layout = document.querySelector('.layout');
            b.setAttribute('aria-expanded', String(layout.classList.toggle('menu-open')));
            return;
        }
        case 'logout':
            await post('logout');
            state.user = null;
            state.catalog = { page: 1, size: 10 };
            state.audit = { page: 1, size: 15 };
            state.stats = {};
            state.compare.clear();
            state.bookingFilter = '';
            state.rows = [];
            history.replaceState(null, '', location.pathname);
            state.authTab = 'login';
            return renderAuth();
        case 'page':
            state[b.dataset.scope].page = Number(b.dataset.page);
            return renderPage();
        case 'catalog-reset': return reset('catalog');
        case 'audit-reset': return reset('audit');
        case 'stats-reset': return reset('stats');
        case 'detail': return showDetail(id);
        case 'compare': return compare();
        case 'clear-compare':
            state.compare.clear();
            return renderPage();
        case 'review': return reviewDialog(id);
        case 'complete': return completionDialog(id);
        case 'cancel': return confirmDialog('撤回预约', '撤回这条预约申请？', 'cancel', { booking_id: id });
        case 'dataset':
            state.dataset = b.dataset.kind;
            return renderPage();
        case 'edit-data': return dataDialog(id);
        case 'new-data': return dataDialog(null);
        case 'remove-data': return confirmDialog('删除' + kinds[state.dataset], '将删除所选记录。数据库会检查已有引用。', 'remove', { kind: state.dataset, id });
        case 'new-maintenance': {
            const opts = await instrumentsForManager();
            return openDialog('新建维保工单', form('maintain', field('维修仪器', select('instrument_id', opts, '', '请选择', true)) + field('开始时间', inp('starts_at', '', 'datetime-local', 'required')) + field('结束时间', inp('ends_at', '', 'datetime-local', 'required')) + field('维修原因', '<textarea required maxlength="300" name="reason"></textarea>'), '创建工单'));
        }
        case 'close-maintenance': return confirmDialog('关闭维保工单', '确认维修完成并关闭这张工单？', 'close-maintenance', { maintenance_id: id });
        case 'user-dialog': return userDialog(id);
        case 'candidate': return candidateDialog(id);
        case 'xml-out': return download('export-xml', {}, '仪器目录.xml');
        case 'linked-records': return relatedRecords(id);
        case 'word': return download('report-word', state.stats, '仪器使用统计.docx');
        case 'sync': {
            const result = await post('sync-catalog', { mode: b.dataset.mode });
            inform('已新增 ' + result.added + ' 条，跳过 ' + result.skipped + ' 条。');
            return renderPage();
        }
        case 'drill': {
            const levels = { campus: 'campus_id', lab: 'lab_id', instrument: 'instrument_id' };
            if (levels[b.dataset.level])
                state.stats[levels[b.dataset.level]] = id;
            return renderPage();
        }
        case 'drill-up': {
            for (const f of ['instrument_id', 'lab_id', 'campus_id'])
                if (state.stats[f]) {
                    delete state.stats[f];
                    break;
                }
            return renderPage();
        }
    }
}
document.addEventListener('click', async (ev) => {
    const b = ev.target.closest('[data-action]');
    if (!b || b.disabled)
        return;
    b.disabled = true;
    try {
        await clickAction(b);
    }
    catch (err) {
        inform(err.message);
    }
    finally {
        if (b.isConnected)
            b.disabled = false;
    }
});
document.addEventListener('change', ev => {
    const el = ev.target;
    if (el.matches('[data-compare]')) {
        if (el.checked && state.compare.size >= 3) {
            el.checked = false;
            inform('最多选择三台仪器。');
            return;
        }
        if (el.checked)
            state.compare.add(el.dataset.compare);
        else
            state.compare.delete(el.dataset.compare);
        const b = document.querySelector('#compare-btn');
        if (b) {
            b.textContent = '比较所选（' + state.compare.size + '）';
            b.disabled = state.compare.size < 2;
        }
    }
    if (el.name === 'bookingFilter') {
        state.bookingFilter = el.value;
        renderPage();
    }
    if (el.name === 'metric') {
        state.metric = el.value;
        renderPage();
    }
    if (el.name === 'decision' && el.form?.dataset.form === 'candidate') {
        const approved = el.value === 'APPROVED';
        const fields = document.querySelector('#publish-fields');
        fields.hidden = !approved;
        fields.querySelectorAll('select').forEach(s => { s.disabled = !approved; s.required = approved; });
    }
    if (el.name === 'campus_id' && ['stats', 'catalog'].includes(el.form?.dataset.form)) {
        const lab = el.form.elements.lab_id;
        const previous = lab.value;
        const rows = (state.options.labs || []).filter(l => !el.value || l.campus_id == el.value);
        lab.innerHTML = opt('', '全部') + rows.map(x => opt(x.id, x.name, previous)).join('');
    }
});
async function submitForm(f) {
    const a = f.dataset.form, values = Object.fromEntries(new FormData(f));
    if (a === 'login') {
        await post('login', values);
        state.user = await api('session');
        state.options = await api('options');
        return renderPage();
    }
    if (a === 'register') {
        await post('register', values);
        state.authTab = 'login';
        renderAuth();
        inform('申请已提交，审核通过后即可登录。');
        return;
    }
    if (['catalog', 'stats', 'audit'].includes(a)) {
        if (values.from && values.to && values.from > values.to)
            throw Error('结束日期应晚于或等于开始日期。');
        state[a] = a === 'stats' ? values : { ...values, size: state[a].size, page: 1 };
        return renderPage();
    }
    if (a === 'page') {
        state[f.dataset.scope].page = Number(values.page);
        return renderPage();
    }
    if (a === 'xml') {
        const file = values.xmlfile;
        if (!file?.size)
            throw Error('请选择有效的 XML 文件。');
        const result = await post('import-xml', { xml: await file.text() });
        inform('已新增 ' + result.added + ' 条，跳过 ' + result.skipped + ' 条。');
        return renderPage();
    }
    if ((a === 'maintain' || a === 'save' && values.kind === 'slot') && values.starts_at >= values.ends_at)
        throw Error('结束时间必须晚于开始时间。');
    if (a === 'complete' && values.started_at >= values.ended_at)
        throw Error('结束时间必须晚于开始时间。');
    let action = a;
    if (a === 'confirm') {
        action = values._action;
        delete values._action;
    }
    if (a === 'candidate')
        action = 'review-candidate';
    await post(action, values);
    if (['save', 'remove', 'review-candidate'].includes(action))
        state.options = await api('options');
    closeDialog();
    if (action === 'book') {
        state.bookingFilter = '';
        inform('预约已提交，等待实验室审核。');
        return navigate('bookings');
    }
    inform('操作已保存。');
    return renderPage();
}
document.addEventListener('submit', async (ev) => {
    const f = ev.target;
    if (!f.dataset.form)
        return;
    ev.preventDefault();
    if (f.dataset.busy)
        return;
    f.dataset.busy = '1';
    const box = f.querySelector('[data-error]');
    if (box)
        box.textContent = '';
    const button = ev.submitter || f.querySelector('button:not([type=button])');
    if (button)
        button.disabled = true;
    try {
        await submitForm(f);
    }
    catch (err) {
        if (box?.isConnected)
            box.textContent = err.message;
        else
            inform(err.message);
    }
    finally {
        delete f.dataset.busy;
        if (button?.isConnected)
            button.disabled = false;
    }
});
window.addEventListener('hashchange', () => { if (state.user)
    renderPage(); });
async function start() {
    try {
        [state.user, state.options] = await Promise.all([api('session'), api('options')]);
        if (state.user)
            await renderPage();
        else
            renderAuth();
    }
    catch (error) {
        app.innerHTML = authShell('<h2>无法连接工作台</h2><div class="error">' + e(error.message) + '</div><p class="hint">确认本机服务和数据库已启动后重新加载。</p><button id="retry">重新连接</button>');
        document.querySelector('#retry').addEventListener('click', start);
    }
}
start();
