import { Client, type IMessage } from '@stomp/stompjs';
import { useEffect, useRef, useState } from 'react';
import type { InboxItemResponse } from '../../types/api';

export type SocketConnectionState = 'CONNECTED' | 'RECONNECTING' | 'DISCONNECTED';

interface UseNotificationSocketOptions {
  userId: string;
  onMessage: (item: InboxItemResponse) => void;
  onReconnect?: () => void;
}

export function useNotificationSocket({
  userId,
  onMessage,
  onReconnect,
}: UseNotificationSocketOptions): SocketConnectionState {
  const [state, setState] = useState<SocketConnectionState>('RECONNECTING');
  const onMessageRef = useRef(onMessage);
  const onReconnectRef = useRef(onReconnect);
  const hasConnectedOnceRef = useRef(false);

  useEffect(() => {
    onMessageRef.current = onMessage;
  }, [onMessage]);

  useEffect(() => {
    onReconnectRef.current = onReconnect;
  }, [onReconnect]);

  useEffect(() => {
    const trimmedUser = userId.trim();
    if (!trimmedUser) {
      setState('DISCONNECTED');
      return;
    }

    hasConnectedOnceRef.current = false;
    setState('RECONNECTING');

    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const brokerURL = `${protocol}//${window.location.host}/ws`;

    const client = new Client({
      brokerURL,
      reconnectDelay: 3000,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      onConnect: () => {
        setState('CONNECTED');
        if (hasConnectedOnceRef.current) {
          onReconnectRef.current?.();
        }
        hasConnectedOnceRef.current = true;

        client.subscribe(`/topic/users/${trimmedUser}/notifications`, (frame: IMessage) => {
          try {
            const parsed = JSON.parse(frame.body) as InboxItemResponse;
            if (parsed && parsed.eventId) {
              onMessageRef.current(parsed);
            }
          } catch {
            // Ignore malformed frames
          }
        });
      },
      onStompError: () => {
        setState('RECONNECTING');
      },
      onWebSocketClose: () => {
        setState((prev) => (prev === 'DISCONNECTED' ? 'DISCONNECTED' : 'RECONNECTING'));
      },
      onWebSocketError: () => {
        setState('RECONNECTING');
      },
    });

    client.activate();

    return () => {
      setState('DISCONNECTED');
      void client.deactivate();
    };
  }, [userId]);

  return state;
}
