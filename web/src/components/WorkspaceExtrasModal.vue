<script setup lang="ts">
import { ref, watch } from 'vue';
import { message } from 'ant-design-vue';
import { DeleteOutlined, PlusOutlined, SendOutlined, TeamOutlined } from '@ant-design/icons-vue';
import type { SpaceMember, TeamSpace, WebhookItem } from '../api/omiApi';
import {
  createSpace,
  createWebhook,
  deleteWebhook,
  listSpaceMembers,
  listWebhooks,
  removeSpaceMember,
  testWebhook,
  upsertSpaceMember
} from '../api/omiApi';

const props = defineProps<{
  token: string;
  spaces: TeamSpace[];
  activeSpaceId: number | null;
  spaceModalOpen: boolean;
  webhookModalOpen: boolean;
}>();

const emit = defineEmits<{
  (e: 'update:spaceModalOpen', val: boolean): void;
  (e: 'update:webhookModalOpen', val: boolean): void;
  (e: 'spacesChanged', selectId?: number): void;
}>();

const newSpaceName = ref('');
const newSpaceDesc = ref('');
const creatingSpace = ref(false);

const managedSpaceId = ref<number | null>(null);
const members = ref<SpaceMember[]>([]);
const inviteUsername = ref('');
const inviteRole = ref<'OWNER' | 'EDITOR' | 'VIEWER'>('EDITOR');
const loadingMembers = ref(false);

const webhooks = ref<WebhookItem[]>([]);
const whName = ref('');
const whPlatform = ref<'wecom' | 'feishu' | 'dingtalk' | 'slack' | 'generic'>('feishu');
const whUrl = ref('');
const whSecret = ref('');
const savingWh = ref(false);
const testingWhId = ref<number | null>(null);

const platformLabels: Record<string, string> = {
  wecom: '企业微信',
  feishu: '飞书卡片',
  dingtalk: '钉钉',
  slack: 'Slack',
  generic: '通用 JSON'
};

async function loadMembers(spaceId: number | null) {
  if (!spaceId) {
    members.value = [];
    return;
  }
  loadingMembers.value = true;
  try {
    members.value = await listSpaceMembers(props.token, spaceId);
  } catch (err) {
    message.error(err instanceof Error ? err.message : '加载成员失败');
  } finally {
    loadingMembers.value = false;
  }
}

async function handleCreateSpace() {
  if (!newSpaceName.value.trim()) {
    message.warning('请输入团队空间名称');
    return;
  }
  creatingSpace.value = true;
  try {
    const created = await createSpace(props.token, newSpaceName.value.trim(), newSpaceDesc.value.trim());
    newSpaceName.value = '';
    newSpaceDesc.value = '';
    message.success(`已创建团队空间「${created.name}」`);
    managedSpaceId.value = created.id;
    emit('spacesChanged', created.id);
    await loadMembers(created.id);
  } catch (err) {
    message.error(err instanceof Error ? err.message : '创建空间失败');
  } finally {
    creatingSpace.value = false;
  }
}

async function handleInviteMember() {
  if (!managedSpaceId.value || !inviteUsername.value.trim()) {
    message.warning('请输入已有账号用户名');
    return;
  }
  try {
    members.value = await upsertSpaceMember(
      props.token,
      managedSpaceId.value,
      inviteUsername.value.trim(),
      inviteRole.value
    );
    inviteUsername.value = '';
    message.success('已更新空间成员权限');
    emit('spacesChanged');
  } catch (err) {
    message.error(err instanceof Error ? err.message : '添加成员失败');
  }
}

async function handleRemoveMember(memberUserId: number) {
  if (!managedSpaceId.value) return;
  try {
    await removeSpaceMember(props.token, managedSpaceId.value, memberUserId);
    members.value = members.value.filter((m) => m.userId !== memberUserId);
    message.success('已移除成员');
    emit('spacesChanged');
  } catch (err) {
    message.error(err instanceof Error ? err.message : '移除成员失败');
  }
}

async function loadWebhooks() {
  try {
    webhooks.value = await listWebhooks(props.token, props.activeSpaceId);
  } catch (err) {
    message.error(err instanceof Error ? err.message : '加载 Webhook 失败');
  }
}

async function handleCreateWebhook() {
  if (!whName.value.trim() || !whUrl.value.trim()) {
    message.warning('请填写名称与 Webhook 地址');
    return;
  }
  savingWh.value = true;
  try {
    await createWebhook(props.token, {
      spaceId: props.activeSpaceId,
      name: whName.value.trim(),
      platform: whPlatform.value,
      endpointUrl: whUrl.value.trim(),
      secret: whSecret.value.trim()
    });
    whName.value = '';
    whUrl.value = '';
    whSecret.value = '';
    message.success('已添加待办推送 Webhook');
    await loadWebhooks();
  } catch (err) {
    message.error(err instanceof Error ? err.message : '保存 Webhook 失败');
  } finally {
    savingWh.value = false;
  }
}

async function handleTestWebhook(id: number) {
  testingWhId.value = id;
  try {
    const res = await testWebhook(props.token, id);
    if (res.delivered) {
      message.success(`测试卡片已送达（HTTP ${res.httpStatus} · ${res.elapsedMs}ms）`);
    } else {
      message.error(`推送失败：${res.message}`);
    }
  } catch (err) {
    message.error(err instanceof Error ? err.message : '测试失败');
  } finally {
    testingWhId.value = null;
  }
}

async function handleDeleteWebhook(id: number) {
  try {
    await deleteWebhook(props.token, id);
    webhooks.value = webhooks.value.filter((w) => w.id !== id);
    message.success('已删除 Webhook');
  } catch (err) {
    message.error(err instanceof Error ? err.message : '删除失败');
  }
}

watch(
  () => props.spaceModalOpen,
  (open) => {
    if (open) {
      managedSpaceId.value = props.activeSpaceId ?? props.spaces[0]?.id ?? null;
      void loadMembers(managedSpaceId.value);
    }
  }
);

watch(managedSpaceId, (id) => {
  if (props.spaceModalOpen) {
    void loadMembers(id);
  }
});

watch(
  () => props.webhookModalOpen,
  (open) => {
    if (open) {
      void loadWebhooks();
    }
  }
);
</script>

<template>
  <!-- Team Spaces & RBAC Modal -->
  <a-modal
    :open="spaceModalOpen"
    title="团队共享知识空间与权限"
    :footer="null"
    width="560px"
    @cancel="emit('update:spaceModalOpen', false)"
  >
    <div class="extras-stack">
      <div class="extras-card">
        <div class="extras-title"><PlusOutlined /> 创建新空间</div>
        <div class="extras-row">
          <a-input v-model:value="newSpaceName" placeholder="空间名称（如 产品研发部 / 会议室 A）" />
          <a-button type="primary" :loading="creatingSpace" @click="handleCreateSpace">创建</a-button>
        </div>
        <a-input v-model:value="newSpaceDesc" placeholder="空间说明（选填）" style="margin-top: 8px" />
      </div>

      <div v-if="spaces.length > 0" class="extras-card">
        <div class="extras-head">
          <span class="extras-title"><TeamOutlined /> 成员与角色管理</span>
          <a-select
            v-model:value="managedSpaceId"
            size="small"
            style="width: 190px"
            :options="spaces.map((s) => ({ label: `${s.name} (${s.myRole})`, value: s.id }))"
          />
        </div>

        <div class="extras-row" style="margin: 10px 0">
          <a-input v-model:value="inviteUsername" placeholder="输入已有用户名添加成员" />
          <a-select v-model:value="inviteRole" style="width: 112px">
            <a-select-option value="EDITOR">可编辑</a-select-option>
            <a-select-option value="VIEWER">仅查看</a-select-option>
            <a-select-option value="OWNER">管理员</a-select-option>
          </a-select>
          <a-button type="primary" ghost @click="handleInviteMember">添加</a-button>
        </div>

        <div v-if="loadingMembers" class="extras-muted">加载成员中…</div>
        <div v-else class="member-list">
          <div v-for="m in members" :key="m.userId" class="member-row">
            <div>
              <strong>{{ m.displayName || m.username }}</strong>
              <span class="extras-muted" style="margin-left: 6px">@{{ m.username }}</span>
            </div>
            <div style="display: flex; align-items: center; gap: 8px">
              <span class="role-tag">{{ m.role }}</span>
              <a-button
                v-if="m.role !== 'OWNER'"
                size="small"
                type="text"
                danger
                @click="handleRemoveMember(m.userId)"
              >
                <DeleteOutlined />
              </a-button>
            </div>
          </div>
        </div>
      </div>
    </div>
  </a-modal>

  <!-- Enterprise Webhook Cards Modal -->
  <a-modal
    :open="webhookModalOpen"
    title="待办与纪要 Webhook 推送（企微 / 飞书 / 钉钉 / Slack）"
    :footer="null"
    width="600px"
    @cancel="emit('update:webhookModalOpen', false)"
  >
    <div class="extras-stack">
      <div class="extras-card">
        <div class="extras-title">新增推送通道（范围：{{ activeSpaceId ? `当前团队空间 #${activeSpaceId}` : '个人记忆' }}）</div>
        <div class="extras-row" style="margin-top: 8px">
          <a-select v-model:value="whPlatform" style="width: 120px">
            <a-select-option value="wecom">企业微信</a-select-option>
            <a-select-option value="feishu">飞书卡片</a-select-option>
            <a-select-option value="dingtalk">钉钉</a-select-option>
            <a-select-option value="slack">Slack</a-select-option>
            <a-select-option value="generic">通用 JSON</a-select-option>
          </a-select>
          <a-input v-model:value="whName" placeholder="通道名称（如 研发群机器人）" />
        </div>
        <a-input v-model:value="whUrl" placeholder="Webhook URL (https://...)" style="margin-top: 8px" />
        <div class="extras-row" style="margin-top: 8px">
          <a-input-password v-model:value="whSecret" placeholder="签名密钥 Secret（选填，支持飞书与通用 HMAC）" />
          <a-button type="primary" :loading="savingWh" @click="handleCreateWebhook">添加通道</a-button>
        </div>
      </div>

      <div class="extras-card">
        <div class="extras-title">已配置通道（{{ webhooks.length }}）</div>
        <div v-if="webhooks.length === 0" class="extras-muted" style="margin-top: 8px">
          暂无推送通道，录音归档后将自动把摘要与待办卡片推送到已启用的群机器人
        </div>
        <div v-else class="member-list" style="margin-top: 8px">
          <div v-for="w in webhooks" :key="w.id" class="member-row">
            <div style="min-width: 0; flex: 1">
              <div style="display: flex; align-items: center; gap: 6px">
                <span class="role-tag">{{ platformLabels[w.platform] || w.platform }}</span>
                <strong>{{ w.name }}</strong>
              </div>
              <div class="extras-url">{{ w.endpointUrl }}</div>
            </div>
            <div style="display: flex; align-items: center; gap: 6px; flex-shrink: 0">
              <a-button size="small" :loading="testingWhId === w.id" @click="handleTestWebhook(w.id)">
                <template #icon><SendOutlined /></template>
                测试
              </a-button>
              <a-button size="small" type="text" danger @click="handleDeleteWebhook(w.id)">
                <DeleteOutlined />
              </a-button>
            </div>
          </div>
        </div>
      </div>
    </div>
  </a-modal>
</template>

<style scoped>
.extras-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-top: 4px;
}

.extras-card {
  background: #f8fafc;
  border: 1px solid #e6ebf2;
  border-radius: 12px;
  padding: 12px 14px;
}

.extras-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.extras-title {
  font-size: 13.5px;
  font-weight: 700;
  color: #0f172a;
}

.extras-row {
  display: flex;
  gap: 8px;
}

.extras-muted {
  font-size: 12px;
  color: #64748b;
}

.extras-url {
  font-size: 11.5px;
  color: #64748b;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  margin-top: 2px;
}

.member-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.member-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  background: #ffffff;
  border: 1px solid #e6ebf2;
  border-radius: 10px;
  padding: 8px 10px;
}

.role-tag {
  font-size: 11px;
  font-weight: 600;
  color: #1d63ed;
  background: #eff6ff;
  padding: 2px 7px;
  border-radius: 6px;
}
</style>
