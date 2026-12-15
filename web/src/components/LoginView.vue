<script setup lang="ts">
import { ref } from 'vue';
import { LockOutlined, UserOutlined } from '@ant-design/icons-vue';
import type { LoginResult } from '../api/omiApi';
import { login, register } from '../api/omiApi';

const emit = defineEmits<{
  (e: 'authenticated', result: LoginResult): void;
}>();

const registerMode = ref(false);
const username = ref('admin');
const password = ref('omi123456');
const displayName = ref('');
const loading = ref(false);
const errorText = ref('');

async function submit() {
  if (!username.value.trim() || !password.value) {
    errorText.value = '请输入账号和密码';
    return;
  }
  loading.value = true;
  errorText.value = '';
  try {
    const result = registerMode.value
      ? await register(username.value.trim(), password.value, displayName.value.trim() || username.value.trim())
      : await login(username.value.trim(), password.value);
    emit('authenticated', result);
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '登录失败，请检查服务是否已启动';
  } finally {
    loading.value = false;
  }
}
</script>

<template>
  <div class="login-wrap">
    <div class="login-card">
      <div class="login-brand">
        <div class="omi-brand-badge" style="width: 44px; height: 44px; font-size: 20px; border-radius: 14px">O</div>
        <div>
          <div class="login-title">Omi AI 工作台</div>
          <div class="login-sub">零云端私有部署 · 本地声纹、波形与文档记忆库</div>
        </div>
      </div>

      <div class="omi-pill-tabs" style="margin: 20px 0 18px">
        <button class="omi-pill-tab" :class="{ active: !registerMode }" @click="registerMode = false">账号登录</button>
        <button class="omi-pill-tab" :class="{ active: registerMode }" @click="registerMode = true">注册新账号</button>
      </div>

      <a-space direction="vertical" :size="12" style="width: 100%">
        <a-input v-model:value="username" size="large" placeholder="账号（默认 admin）">
          <template #prefix><UserOutlined style="color: #94a3b8" /></template>
        </a-input>
        <a-input v-if="registerMode" v-model:value="displayName" size="large" placeholder="昵称（选填）" />
        <a-input-password
          v-model:value="password"
          size="large"
          placeholder="密码（默认 omi123456）"
          @pressEnter="submit"
        >
          <template #prefix><LockOutlined style="color: #94a3b8" /></template>
        </a-input-password>
        <a-button type="primary" size="large" block :loading="loading" @click="submit">
          {{ registerMode ? '注册并进入工作台' : '登录工作台' }}
        </a-button>
      </a-space>

      <div v-if="errorText" class="login-error">{{ errorText }}</div>
    </div>
  </div>
</template>

<style scoped>
.login-wrap {
  height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: radial-gradient(circle at top left, #e8f1ff, #f4f6fa 55%);
  padding: 20px;
}

.login-card {
  width: 100%;
  max-width: 410px;
  background: #ffffff;
  border-radius: 22px;
  padding: 28px;
  border: 1px solid #e6ebf2;
  box-shadow: 0 20px 50px rgba(15, 23, 42, 0.08);
}

.login-brand {
  display: flex;
  align-items: center;
  gap: 14px;
}

.login-title {
  font-size: 20px;
  font-weight: 700;
  color: #0f172a;
}

.login-sub {
  font-size: 12.5px;
  color: #64748b;
  margin-top: 2px;
}

.login-error {
  margin-top: 12px;
  text-align: center;
  color: #dc2626;
  font-size: 13px;
}
</style>
