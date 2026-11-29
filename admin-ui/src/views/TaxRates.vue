<template>
  <div>
    <div class="page-head">
      <h1>销售税</h1>
      <div class="head-actions">
        <el-button type="primary" @click="edit({})">添加税率</el-button>
      </div>
    </div>
    <el-alert type="info" :closable="false" style="margin-bottom:16px"
              title="按收货国家设置税率；美国等按州收税的国家，为每个州分别添加（州填两位代码，如 CA）。只要某个国家设置了州税率，顾客下单时就必须填州。没有设置税率的国家不加税（例如国内价格已含增值税）。税率变化时请及时更新，本站不会自动同步。" />
    <el-card>
      <el-table :data="rates" v-loading="loading" row-key="id" empty-text="还没有设置税率，所有订单都不加税">
        <el-table-column label="国家" width="120">
          <template #default="{ row }"><span class="mono">{{ row.country }}</span> {{ countries[row.country] || '' }}</template>
        </el-table-column>
        <el-table-column label="州 / 省" width="120">
          <template #default="{ row }"><span class="mono">{{ row.region || '全国' }}</span></template>
        </el-table-column>
        <el-table-column label="税率" width="110">
          <template #default="{ row }">{{ percent(row.rate) }}</template>
        </el-table-column>
        <el-table-column label="运费计税" width="100">
          <template #default="{ row }">{{ row.includeShipping ? '是' : '否' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }"><el-tag size="small" :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</el-tag></template>
        </el-table-column>
        <el-table-column label="操作" min-width="140">
          <template #default="{ row }">
            <el-button link type="primary" @click="edit(row)">修改</el-button>
            <el-button link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="form.visible" :title="form.id ? '修改税率' : '添加税率'" width="min(460px, 94vw)">
      <el-form label-position="top">
        <el-form-item label="国家（两位代码）"><el-input v-model="form.country" maxlength="2" placeholder="US" /></el-form-item>
        <el-form-item label="州 / 省（留空表示整个国家）"><el-input v-model="form.region" maxlength="20" placeholder="CA" /></el-form-item>
        <el-form-item label="税率（%）">
          <el-input-number v-model="form.percent" :min="0" :max="50" :precision="2" :step="0.25" />
        </el-form-item>
        <el-form-item><el-checkbox v-model="form.includeShipping">运费也计税</el-checkbox></el-form-item>
        <el-form-item><el-checkbox v-model="form.enabled">启用</el-checkbox></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="form.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, errorText } from '../api'

const rates = ref([])
const loading = ref(false)
const saving = ref(false)
const countries = ref({})
const form = ref({ visible: false })

const percent = rate => (Number(rate) * 100).toFixed(2).replace(/\.?0+$/, '') + '%'

async function load() {
  loading.value = true
  try {
    rates.value = await api.get('/api/admin/tax-rates')
  } catch (e) {
    ElMessage.error(errorText(e))
  } finally {
    loading.value = false
  }
}

function edit(row) {
  form.value = {
    visible: true,
    id: row.id || null,
    country: row.country || 'US',
    region: row.region || '',
    percent: row.rate != null ? Number(row.rate) * 100 : 0,
    includeShipping: Boolean(row.includeShipping),
    enabled: row.enabled !== false
  }
}

async function save() {
  const f = form.value
  // 百分比转成小数，保留 4 位（7.25% → 0.0725）
  const body = {
    country: f.country.trim().toUpperCase(),
    region: f.region.trim().toUpperCase() || null,
    rate: Number((f.percent / 100).toFixed(4)),
    includeShipping: f.includeShipping,
    enabled: f.enabled
  }
  saving.value = true
  try {
    if (f.id) await api.put('/api/admin/tax-rates/' + f.id, body)
    else await api.post('/api/admin/tax-rates', body)
    form.value.visible = false
    ElMessage.success('已保存')
    await load()
  } catch (e) {
    ElMessage.error(errorText(e))
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`删除 ${row.country} ${row.region || '全国'} 的税率？之后该地区的订单不再加税。`, '删除税率', { type: 'warning' })
    await api.del('/api/admin/tax-rates/' + row.id)
    await load()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(errorText(e))
  }
}

onMounted(async () => {
  load()
  try {
    const list = await api.get('/api/countries')
    countries.value = Object.fromEntries(list.map(c => [c.code, c.name]))
  } catch {
    // 国家名称只用于显示
  }
})
</script>
