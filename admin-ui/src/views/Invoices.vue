<template>
  <div>
    <div class="page-head">
      <h1>发票</h1>
    </div>
    <el-alert type="info" :closable="false" style="margin-bottom:16px"
              title="顾客在订单查询页申请发票。请在税务系统（电子税务局等）开好后，在这里上传 PDF，系统会发邮件通知顾客下载；抬头或税号有误时退回，顾客可以修改后重新提交。" />
    <el-card>
      <el-tabs v-model="tab" @tab-change="() => { pageNo = 0; load() }">
        <el-tab-pane label="待开具" name="REQUESTED" />
        <el-tab-pane label="已开具" name="ISSUED" />
        <el-tab-pane label="已退回" name="REJECTED" />
        <el-tab-pane label="全部" name="" />
      </el-tabs>
      <el-table :data="page.items" v-loading="loading" row-key="id" empty-text="暂无发票申请">
        <el-table-column label="订单号" min-width="170">
          <template #default="{ row }">
            <span class="mono">{{ row.orderNo }}</span>
            <div class="muted small">申请于 {{ dateTime(row.createdAt) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="抬头" min-width="220">
          <template #default="{ row }">
            <el-tag size="small" :type="row.titleType === 'COMPANY' ? 'warning' : 'info'">{{ row.titleType === 'COMPANY' ? '企业' : '个人' }}</el-tag>
            {{ row.title }}
            <div v-if="row.taxNo" class="muted small mono">税号 {{ row.taxNo }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="email" label="接收邮箱" min-width="180" />
        <el-table-column label="状态" width="150">
          <template #default="{ row }">
            <el-tag size="small" :type="STATE[row.state]?.type">{{ STATE[row.state]?.label || row.state }}</el-tag>
            <div v-if="row.note" class="muted small">{{ row.note }}</div>
            <div v-if="row.issuedAt" class="muted small">{{ dateTime(row.issuedAt) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="210">
          <template #default="{ row }">
            <template v-if="row.state === 'REQUESTED'">
              <el-button link type="primary" @click="pick(row)">上传发票 PDF</el-button>
              <el-button link type="danger" @click="reject(row)">退回</el-button>
            </template>
            <el-button v-if="row.state === 'ISSUED'" link type="primary" @click="download(row)">下载 {{ row.fileName }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <el-pagination layout="total, prev, pager, next" :total="page.totalItems" :page-size="20"
                       :current-page="pageNo + 1" @current-change="p => { pageNo = p - 1; load() }" />
      </div>
    </el-card>
    <input ref="fileInput" type="file" accept="application/pdf,.pdf" hidden @change="upload">
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, errorText } from '../api'
import { dateTime } from '../format'

const STATE = {
  REQUESTED: { label: '待开具', type: 'warning' },
  ISSUED: { label: '已开具', type: 'success' },
  REJECTED: { label: '已退回', type: 'danger' }
}
const tab = ref('REQUESTED')
const pageNo = ref(0)
const page = ref({ items: [], totalItems: 0 })
const loading = ref(false)
const fileInput = ref(null)
let target = null

async function load() {
  loading.value = true
  try {
    page.value = await api.get('/api/admin/invoices', { state: tab.value, page: pageNo.value })
  } catch (e) {
    ElMessage.error(errorText(e))
  } finally {
    loading.value = false
  }
}

function pick(row) {
  target = row
  fileInput.value.value = ''
  fileInput.value.click()
}

async function upload(e) {
  const file = e.target.files[0]
  if (!file || !target) return
  const data = new FormData()
  data.append('file', file)
  try {
    await api.upload('/api/admin/invoices/' + target.id + '/file', data)
    ElMessage.success('已上传，系统会发邮件通知顾客下载')
    await load()
  } catch (err) {
    ElMessage.error(errorText(err))
  }
}

async function reject(row) {
  try {
    const { value } = await ElMessageBox.prompt('退回原因（顾客会看到，例如“抬头请填写公司全称”）', '退回发票申请', {
      inputValidator: v => Boolean(v && v.trim() && v.length <= 500) || '请填写 1 至 500 字'
    })
    await api.post('/api/admin/invoices/' + row.id + '/reject', { note: value })
    ElMessage.success('已退回')
    await load()
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') ElMessage.error(errorText(err))
  }
}

function download(row) {
  window.open('/api/admin/invoices/' + row.id + '/file', '_blank')
}

onMounted(load)
</script>
