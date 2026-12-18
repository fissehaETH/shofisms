import { useCallback, useEffect, useState } from 'react';
import AccountTab from './components/AccountTab';
import AuthScreen from './components/AuthScreen';
import LiveTransactionsTab from './components/LiveTransactionsTab';
import RulesAndSimulatorTab from './components/RulesAndSimulatorTab';
import SalespeopleTab from './components/SalespeopleTab';
import SetupTab from './components/SetupTab';
import {
  clearLocalSalespeople,
  readLocalSalespeople,
  writeLocalSalespeople,
} from './lib/localDeviceDb';
import type {
  AppSettingsPublic,
  AuthResponse,
  DashboardSummary,
  Salesperson,
  SheetSyncStatus,
  SimulateSmsResponse,
  TransactionLog,
  TransactionsResponse,
  UserProfile,
} from './types';

type ActiveTab = 'transactions' | 'salespeople' | 'rules' | 'setup' | 'account';

const TABS: { id: ActiveTab; label: string }[] = [
  { id: 'transactions', label: 'Live Transactions' },
  { id: 'salespeople', label: 'Salespeople' },
  { id: 'rules', label: 'Rules & Simulator' },
  { id: 'setup', label: 'Setup & Webhook' },
  { id: 'account', label: 'Account' },
];

const EMPTY_SUMMARY: DashboardSummary = {
  totalVerifiedToday: 0,
  verifiedCountToday: 0,
  totalCount: 0,
  sentCount: 0,
  ignoredCount: 0,
  failedCount: 0,
  activeSalesperson: null,
  activeSalespeople: [],
};

const EMPTY_SETTINGS: AppSettingsPublic = {
  bankWhitelist: [],
  hideAccountBalance: false,
  ignoreDebitsAndOtps: false,
  webhookApiKey: '',
  hasBotToken: false,
  botTokenMasked: '',
  botUsername: null,
};

async function apiJson<T>(
  url: string,
  token: string | null,
  init?: RequestInit
): Promise<T> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
  };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  const response = await fetch(url, {
    ...init,
    headers: {
      ...headers,
      ...(init?.headers as Record<string, string> | undefined),
    },
  });
  const data = (await response.json()) as T & { error?: string };
  if (!response.ok) {
    throw new Error(data.error || `Request failed (${response.status})`);
  }
  return data;
}

export default function App() {
  // Session token strictly held in React memory (never persisted in localStorage/sessionStorage)
  const [authToken, setAuthToken] = useState<string | null>(null);
  const [currentUser, setCurrentUser] = useState<UserProfile | null>(null);
  const [persistentEncryptionKey, setPersistentEncryptionKey] = useState(true);
  const [lastSheetSync, setLastSheetSync] = useState<SheetSyncStatus | null>(null);

  const [activeTab, setActiveTab] = useState<ActiveTab>('transactions');
  const [transactions, setTransactions] = useState<TransactionLog[]>([]);
  const [summary, setSummary] = useState<DashboardSummary>(EMPTY_SUMMARY);
  const [salespeople, setSalespeople] = useState<Salesperson[]>([]);
  const [localStorageMeta, setLocalStorageMeta] = useState<{
    savedAt: string | null;
    engine: 'IndexedDB' | 'LocalStorage';
  }>({ savedAt: null, engine: 'IndexedDB' });
  const [settings, setSettings] = useState<AppSettingsPublic>(EMPTY_SETTINGS);

  const [isLoadingTx, setIsLoadingTx] = useState(false);
  const [txError, setTxError] = useState<string | null>(null);

  const handleSignOut = useCallback(() => {
    setAuthToken(null);
    setCurrentUser(null);
    setTransactions([]);
    setSummary(EMPTY_SUMMARY);
    setSalespeople([]);
    setSettings(EMPTY_SETTINGS);
    setLastSheetSync(null);
    setActiveTab('transactions');
  }, []);

  const fetchTransactions = useCallback(
    async (silent = false) => {
      if (!authToken) return;
      if (!silent) setIsLoadingTx(true);
      try {
        const data = await apiJson<TransactionsResponse>('/api/transactions', authToken);
        setTransactions(data.transactions);
        setSummary(data.summary);
        setTxError(null);
      } catch (err) {
        setTxError(err instanceof Error ? err.message : 'Unable to load transactions.');
      } finally {
        setIsLoadingTx(false);
      }
    },
    [authToken]
  );

  const persistLocalAndSync = useCallback(
    async (nextSalespeople: Salesperson[]) => {
      if (!currentUser || !authToken) return;
      const meta = await writeLocalSalespeople(currentUser.id, nextSalespeople);
      setLocalStorageMeta(meta);
      setSalespeople(nextSalespeople);

      try {
        const synced = await apiJson<{
          salespeople: Salesperson[];
          sheetSync?: SheetSyncStatus;
        }>('/api/salespeople/sync', authToken, {
          method: 'PUT',
          body: JSON.stringify({ salespeople: nextSalespeople }),
        });
        setSalespeople(synced.salespeople);
        if (synced.sheetSync) setLastSheetSync(synced.sheetSync);
        await writeLocalSalespeople(currentUser.id, synced.salespeople);
      } catch {
        // Local device copy remains intact even if network temporarily drops
      }
    },
    [authToken, currentUser]
  );

  const initializeWorkspace = useCallback(async () => {
    if (!authToken || !currentUser) return;

    const localData = await readLocalSalespeople(currentUser.id);
    if (localData.savedAt !== null) {
      setSalespeople(localData.salespeople);
      setLocalStorageMeta({ savedAt: localData.savedAt, engine: localData.engine });
      try {
        const res = await apiJson<{
          salespeople: Salesperson[];
          sheetSync?: SheetSyncStatus;
        }>('/api/salespeople/sync', authToken, {
          method: 'PUT',
          body: JSON.stringify({ salespeople: localData.salespeople }),
        });
        if (res.sheetSync) setLastSheetSync(res.sheetSync);
      } catch {
        // Keep local device copy
      }
    } else {
      const data = await apiJson<{ salespeople: Salesperson[] }>('/api/salespeople', authToken);
      const meta = await writeLocalSalespeople(currentUser.id, data.salespeople);
      setSalespeople(data.salespeople);
      setLocalStorageMeta(meta);
    }

    const settingsRes = await apiJson<{ settings: AppSettingsPublic }>('/api/settings', authToken);
    setSettings(settingsRes.settings);
    await fetchTransactions(false);
  }, [authToken, currentUser, fetchTransactions]);

  useEffect(() => {
    if (!authToken || !currentUser) return;
    void initializeWorkspace();
  }, [authToken, currentUser, initializeWorkspace]);

  // Lightweight polling so incoming Android webhook alerts appear live
  useEffect(() => {
    if (!authToken) return;
    const timer = setInterval(() => {
      void fetchTransactions(true);
    }, 8000);
    return () => clearInterval(timer);
  }, [authToken, fetchTransactions]);

  // Automatically sync owner's webhook credentials when opened inside the Android Studio app
  useEffect(() => {
    if (!authToken || !settings.webhookApiKey) return;
    if (typeof window !== 'undefined' && window.ShopPayAndroid?.syncWebhookConfig) {
      const webhookUrl = `${window.location.origin}/api/webhook/sms`;
      window.ShopPayAndroid.syncWebhookConfig(webhookUrl, settings.webhookApiKey);
    }
  }, [authToken, settings.webhookApiKey]);

  const handleRegister = async (payload: {
    email: string;
    phoneNumber: string;
    shopName: string;
    password: string;
  }) => {
    const res = await apiJson<AuthResponse>('/api/auth/register', null, {
      method: 'POST',
      body: JSON.stringify(payload),
    });
    setAuthToken(res.token);
    setCurrentUser(res.user);
    setPersistentEncryptionKey(res.persistentEncryptionKey);
    setLastSheetSync(res.sheetSync);
  };

  const handleLogin = async (payload: { email: string; password: string }) => {
    const res = await apiJson<AuthResponse>('/api/auth/login', null, {
      method: 'POST',
      body: JSON.stringify(payload),
    });
    setAuthToken(res.token);
    setCurrentUser(res.user);
    setPersistentEncryptionKey(res.persistentEncryptionKey);
    setLastSheetSync(res.sheetSync);
  };

  const handleUpdateProfile = async (payload: {
    email: string;
    phoneNumber: string;
    shopName: string;
    currentPassword?: string;
    newPassword?: string;
  }): Promise<SheetSyncStatus> => {
    if (!authToken) throw new Error('Not signed in');
    const res = await apiJson<{ user: UserProfile; sheetSync: SheetSyncStatus }>(
      '/api/auth/profile',
      authToken,
      {
        method: 'PUT',
        body: JSON.stringify(payload),
      }
    );
    setCurrentUser(res.user);
    setLastSheetSync(res.sheetSync);
    return res.sheetSync;
  };

  const handleDeleteAccount = async (password: string) => {
    if (!authToken || !currentUser) return;
    await apiJson<{ ok: boolean }>('/api/auth/profile', authToken, {
      method: 'DELETE',
      body: JSON.stringify({ password }),
    });
    await clearLocalSalespeople(currentUser.id);
    handleSignOut();
  };

  const handleResend = async (txId: string) => {
    if (!authToken) return;
    await apiJson(`/api/transactions/${encodeURIComponent(txId)}/resend`, authToken, {
      method: 'POST',
    });
    await fetchTransactions(true);
  };

  const handleToggleOnDuty = async (id: string) => {
    const nextList = salespeople.map((sp) =>
      sp.id === id ? { ...sp, isOnDuty: !sp.isOnDuty } : sp
    );
    await persistLocalAndSync(nextList);
    await fetchTransactions(true);
  };

  const handleSetAllOnDuty = async (onDuty: boolean) => {
    const nextList = salespeople.map((sp) => ({ ...sp, isOnDuty: onDuty }));
    await persistLocalAndSync(nextList);
    await fetchTransactions(true);
  };

  const handleCreateSalesperson = async (payload: {
    name: string;
    phoneNote: string;
    telegramChatId: string;
    isOnDuty: boolean;
  }) => {
    const cleanName = payload.name.trim();
    const cleanChatId = payload.telegramChatId.trim();
    if (!cleanName || !/^-?\d{5,20}$/.test(cleanChatId)) {
      throw new Error('Name and a numeric Telegram Chat ID (5-20 digits) are required.');
    }

    const newPerson: Salesperson = {
      id: `sp_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 7)}`,
      name: cleanName,
      phoneNote: payload.phoneNote.trim(),
      telegramChatId: cleanChatId,
      isOnDuty: payload.isOnDuty,
      createdAt: new Date().toISOString(),
    };

    const nextList = [...salespeople, newPerson];
    await persistLocalAndSync(nextList);
    await fetchTransactions(true);
  };

  const handleUpdateSalesperson = async (
    id: string,
    payload: { name: string; phoneNote: string; telegramChatId: string }
  ) => {
    const cleanName = payload.name.trim();
    const cleanChatId = payload.telegramChatId.trim();
    if (!cleanName || !/^-?\d{5,20}$/.test(cleanChatId)) {
      throw new Error('Name and a numeric Telegram Chat ID (5-20 digits) are required.');
    }

    const nextList = salespeople.map((sp) =>
      sp.id === id
        ? {
            ...sp,
            name: cleanName,
            phoneNote: payload.phoneNote.trim(),
            telegramChatId: cleanChatId,
          }
        : sp
    );
    await persistLocalAndSync(nextList);
    await fetchTransactions(true);
  };

  const handleDeleteSalesperson = async (id: string) => {
    const remaining = salespeople.filter((sp) => sp.id !== id);
    await persistLocalAndSync(remaining);
    await fetchTransactions(true);
  };

  const handleSyncLocalSalespeople = async () => {
    await persistLocalAndSync(salespeople);
    await fetchTransactions(true);
  };

  const handleUpdateSettings = async (patch: {
    bankWhitelist?: string[];
    hideAccountBalance?: boolean;
    ignoreDebitsAndOtps?: boolean;
    telegramBotToken?: string;
  }): Promise<SheetSyncStatus | undefined> => {
    if (!authToken) return undefined;
    const data = await apiJson<{ settings: AppSettingsPublic; sheetSync?: SheetSyncStatus }>(
      '/api/settings',
      authToken,
      {
        method: 'PUT',
        body: JSON.stringify(patch),
      }
    );
    setSettings(data.settings);
    if (data.sheetSync) {
      setLastSheetSync(data.sheetSync);
    }
    return data.sheetSync;
  };

  const handleSaveBotToken = async (token: string) => {
    await handleUpdateSettings({ telegramBotToken: token });
  };

  const handleTestTelegram = async (options: {
    telegramBotToken?: string;
    sendTestPing: boolean;
  }) => {
    if (!authToken) throw new Error('Not signed in');
    const data = await apiJson<{
      ok: boolean;
      username?: string;
      pingSent?: boolean;
      pingError?: string;
      settings: AppSettingsPublic;
    }>('/api/settings/test-telegram', authToken, {
      method: 'POST',
      body: JSON.stringify(options),
    });
    setSettings(data.settings);
    return data;
  };

  const handleRegenerateKey = async () => {
    if (!authToken) return;
    const data = await apiJson<{ settings: AppSettingsPublic }>(
      '/api/settings/regenerate-key',
      authToken,
      { method: 'POST' }
    );
    setSettings(data.settings);
  };

  const handleFetchAppsScriptCode = async (): Promise<string> => {
    if (!authToken) throw new Error('Not signed in');
    const data = await apiJson<{ code: string }>('/api/apps-script-code', authToken);
    return data.code;
  };

  const handleDownloadAndroidProject = async () => {
    if (!authToken) throw new Error('Not signed in');
    const response = await fetch('/api/android-project.zip', {
      headers: {
        Authorization: `Bearer ${authToken}`,
      },
    });
    if (!response.ok) {
      throw new Error(`Unable to download Android Studio project (${response.status})`);
    }
    const blob = await response.blob();
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = 'ShopPayVerifier-Android.zip';
    document.body.appendChild(link);
    link.click();
    link.remove();
    URL.revokeObjectURL(url);
  };

  const handleSimulateSms = async (payload: { sender: string; message: string }) => {
    if (!authToken) throw new Error('Not signed in');
    const result = await apiJson<SimulateSmsResponse>('/api/test-sms', authToken, {
      method: 'POST',
      body: JSON.stringify({
        ...payload,
        timestamp: new Date().toISOString(),
      }),
    });
    await fetchTransactions(true);
    return result;
  };

  if (!authToken || !currentUser) {
    return <AuthScreen onLogin={handleLogin} onRegister={handleRegister} />;
  }

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900 flex flex-col">
      {/* Three-Zone Top Bar */}
      <header className="sticky top-0 z-20 bg-white border-b border-slate-200">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 h-16 flex items-center justify-between gap-8">
          {/* Zone 1: Single-line Wordmark */}
          <button
            type="button"
            onClick={() => setActiveTab('transactions')}
            className="font-display text-lg font-bold tracking-tight text-slate-900 whitespace-nowrap shrink-0 cursor-pointer"
          >
            ShopPay Verifier
          </button>

          {/* Zone 2: Clean Single-Line Nav Tabs (Desktop) */}
          <nav
            aria-label="Primary sections"
            className="hidden md:flex items-center gap-7 h-full"
          >
            {TABS.map((tab) => {
              const isActive = activeTab === tab.id;
              return (
                <button
                  key={tab.id}
                  type="button"
                  onClick={() => setActiveTab(tab.id)}
                  className={`relative h-full inline-flex items-center text-sm font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                    isActive ? 'text-slate-900' : 'text-slate-500 hover:text-slate-900'
                  }`}
                >
                  {tab.label}
                  {isActive && (
                    <span
                      aria-hidden="true"
                      className="absolute inset-x-0 bottom-0 h-0.5 bg-teal-700"
                    />
                  )}
                </button>
              );
            })}
          </nav>

          {/* Zone 3: Single Primary Action */}
          <div className="shrink-0">
            <button
              type="button"
              onClick={() => setActiveTab('rules')}
              className="min-h-[40px] rounded-lg bg-teal-700 px-4 py-2 text-xs font-medium text-white hover:bg-teal-800 transition-colors whitespace-nowrap shrink-0 cursor-pointer"
            >
              Simulate SMS
            </button>
          </div>
        </div>

        {/* Mobile Tab Strip */}
        <nav
          aria-label="Mobile sections"
          className="md:hidden border-t border-slate-200 px-4 flex items-center gap-4 overflow-x-auto"
        >
          {TABS.map((tab) => {
            const isActive = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                type="button"
                onClick={() => setActiveTab(tab.id)}
                className={`relative py-2.5 text-xs font-medium whitespace-nowrap shrink-0 cursor-pointer ${
                  isActive ? 'text-teal-700' : 'text-slate-500'
                }`}
              >
                {tab.label}
                {isActive && (
                  <span
                    aria-hidden="true"
                    className="absolute inset-x-0 bottom-0 h-0.5 bg-teal-700"
                  />
                )}
              </button>
            );
          })}
        </nav>
      </header>

      {/* Main Content */}
      <main className="flex-1 max-w-7xl w-full mx-auto px-4 sm:px-6 py-6 sm:py-8">
        {activeTab === 'transactions' && (
          <LiveTransactionsTab
            transactions={transactions}
            summary={summary}
            isLoading={isLoadingTx}
            error={txError}
            onRefresh={() => void fetchTransactions(false)}
            onResend={handleResend}
            onSwitchToSalespeople={() => setActiveTab('salespeople')}
            onSwitchToSimulator={() => setActiveTab('rules')}
          />
        )}

        {activeTab === 'salespeople' && (
          <SalespeopleTab
            salespeople={salespeople}
            localStorageMeta={localStorageMeta}
            onToggleOnDuty={handleToggleOnDuty}
            onSetAllOnDuty={handleSetAllOnDuty}
            onCreate={handleCreateSalesperson}
            onUpdate={handleUpdateSalesperson}
            onDelete={handleDeleteSalesperson}
            onSyncLocalToServer={handleSyncLocalSalespeople}
          />
        )}

        {activeTab === 'rules' && (
          <RulesAndSimulatorTab
            settings={settings}
            onUpdateSettings={handleUpdateSettings}
            onSimulateSms={handleSimulateSms}
          />
        )}

        {activeTab === 'setup' && (
          <SetupTab
            settings={settings}
            onSaveBotToken={handleSaveBotToken}
            onTestTelegram={handleTestTelegram}
            onRegenerateKey={handleRegenerateKey}
            onFetchAppsScriptCode={handleFetchAppsScriptCode}
            onDownloadAndroidProject={handleDownloadAndroidProject}
          />
        )}

        {activeTab === 'account' && (
          <AccountTab
            user={currentUser}
            persistentEncryptionKey={persistentEncryptionKey}
            lastSheetSync={lastSheetSync}
            onUpdateProfile={handleUpdateProfile}
            onDeleteAccount={handleDeleteAccount}
            onSignOut={handleSignOut}
          />
        )}
      </main>
    </div>
  );
}
