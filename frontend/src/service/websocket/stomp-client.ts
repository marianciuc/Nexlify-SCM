import { Client, type IMessage } from '@stomp/stompjs';
import { toast } from 'sonner';

import useAuthStore from '@/service/auth/auth-store';
import useEnvironmentStore from '@/service/env/environment-store';

import { useNotificationStore } from './notification-store';

class StompWebSocketService {
    private client: Client | null = null;
    private reconnectTimeout: any = null;

    public connect() {
        if (typeof window === 'undefined') return;
        if (this.client && this.client.active) return;

        const { getBaseUrl } = useEnvironmentStore.getState();
        // Extract host/port from baseUrl or default to 8090/8086
        let wsUrl = 'ws://localhost:8090/ws/connect';
        try {
            const parsed = new URL(getBaseUrl());
            wsUrl = `ws://${parsed.host}/ws/connect`;
        } catch {
            wsUrl = 'ws://localhost:8090/ws/connect';
        }

        // The access token lives in memory only (auth-store); never read it from Web Storage.
        const token = useAuthStore.getState().accessToken;

        this.client = new Client({
            brokerURL: wsUrl,
            connectHeaders: {
                ...(token ? { Authorization: `Bearer ${token}` } : {}),
            },
            // Reconnects reuse the current in-memory token (it rotates on every refresh).
            beforeConnect: () => {
                const current = useAuthStore.getState().accessToken;
                if (this.client) this.client.connectHeaders = current ? { Authorization: `Bearer ${current}` } : {};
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
