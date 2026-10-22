import React from 'react';
import { createRoot } from 'react-dom/client';
import './style.css';
export const apiBaseUrl = import.meta.env.VITE_API_BASE_URL ?? '/api/v1';
createRoot(document.getElementById('root')!).render(<React.StrictMode><main><h1>Larmu</h1><p>함께 시간을 맞추되, 깨는 방식은 각자가 정합니다.</p><p>일정과 계정을 관리하는 웹을 준비하고 있습니다.</p></main></React.StrictMode>);
