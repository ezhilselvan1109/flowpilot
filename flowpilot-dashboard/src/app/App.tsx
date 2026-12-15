import React from 'react';
import { BrowserRouter } from 'react-router-dom';
import { ToastProvider } from '../components/feedback';
import { SessionProvider } from './providers/SessionProvider';
import { SseProvider } from './providers/SseProvider';
import { AppRoutes } from './router';

export const App: React.FC = () => (
  <SessionProvider>
    <ToastProvider>
      <SseProvider>
        <BrowserRouter>
          <AppRoutes />
        </BrowserRouter>
      </SseProvider>
    </ToastProvider>
  </SessionProvider>
);
