import { Client, type IMessage } from '@stomp/stompjs';
import { toast } from 'sonner';

import { apiBaseUrl } from '@/api/http';
import i18n from '@/lib/i18n';
import useAuthStore from '@/service/auth/auth-store';

import { useNotificationStore } from './notification-store';

/**
 * STOMP endpoint on the same gateway as the REST API (`VITE_API_URL`, dev env switcher in dev builds — see
 * `apiBaseUrl`): http → ws, https → wss; a relative/empty base means the page's own origin.
 */
export function stompUrl(base: string): string {
    const origin = typeof window !== 'undefined' ? window.location.origin : 'http://localhost:8090';
    const url = new URL(base || origin, origin);
    url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
    url.pathname = `${url.pathname.replace(/\/$/, '')}/ws/connect`;
    url.search = '';
    url.hash = '';
    return url.toString();
}

/**
 * STOMP CONNECT headers: the bearer token and the UI language (`pl`/`en`/`ru`), which the notification service stores
 * as the recipient's locale for notification texts and e-mails.
 */
export function connectHeaders(token: string | null | undefined, language?: string): Record<string, string> {
    const lang = (language ?? i18n.resolvedLanguage ?? i18n.language ?? '').split('-')[0];
    return {
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...(lang ? { 'Accept-Language': lang } : {}),
    };
}

class StompWebSocketService {
    private client: Client | null = null;
    private reconnectTimeout: any = null;

    public connect() {
        if (typeof window === 'undefined') return;
        if (this.client && this.client.active) return;

        const wsUrl = stompUrl(apiBaseUrl());

        // The access token lives in memory only (auth-store); never read it from Web Storage.
        const token = useAuthStore.getState().accessToken;

        this.client = new Client({
            brokerURL: wsUrl,
            connectHeaders: connectHeaders(token),
            // Reconnects reuse the current in-memory token (it rotates on every refresh) and the current UI language.
            beforeConnect: () => {
                if (this.client) this.client.connectHeaders = connectHeaders(useAuthStore.getState().accessToken);
            },
            debug: () => undefined,
            reconnectDelay: 10000,
            heartbeatIncoming: 15000,
            heartbeatOutgoing: 15000,

            onConnect: () => {
                useNotificationStore.getState().setConnected(true);
                // toast.success('Connected to real-time SCM event bus (STOMP)');

                // Per-user destinations only: the notification service rejects broadcast `/topic/**`
                // subscriptions (F-08) and resolves `/user/...` to this session's user.
                this.client?.subscribe('/user/topic/notifications', (message: IMessage) => {
                    this.handleIncomingNotification(message);
                });

                this.client?.subscribe('/user/topic/orders', (message: IMessage) => {
                    this.handleIncomingNotification(message, 'ORDER');
                });

                this.client?.subscribe('/user/topic/alerts', (message: IMessage) => {
                    this.handleIncomingNotification(message, 'ALERT');
                });
            },

            onDisconnect: () => {
                useNotificationStore.getState().setConnected(false);
            },

            onStompError: (frame) => {
                console.warn('[STOMP Error]', frame.headers['message']);
                useNotificationStore.getState().setConnected(false);
            },

            onWebSocketClose: () => {
                useNotificationStore.getState().setConnected(false);
            },
        });

        try {
            this.client.activate();
        } catch (e) {
            console.warn('[STOMP] Activation deferred:', e);
        }
    }

    private handleIncomingNotification(message: IMessage, defaultType: any = 'ALERT') {
        try {
            const data = JSON.parse(message.body);
            const title = data.title || data.eventName || 'SCM Event';
            const body = data.message || data.description || JSON.stringify(data);
            const type = data.type || defaultType;

            useNotificationStore.getState().addNotification({
                title,
                message: body,
                type,
                referenceId: data.referenceId || data.orderId || data.shipmentId || data.rfqId,
            });

            toast.info(title, {
                description: body,
            });
        } catch {
            useNotificationStore.getState().addNotification({
                title: 'System Notice',
                message: message.body,
                type: defaultType,
            });
        }
    }

    public disconnect() {
        if (this.reconnectTimeout) clearTimeout(this.reconnectTimeout);
        if (this.client) {
            this.client.deactivate();
            this.client = null;
        }
        useNotificationStore.getState().setConnected(false);
    }
}

export const stompService = new StompWebSocketService();
export default stompService;
