import React from 'react';
import ReactDOM from 'react-dom/client';
import { App } from './App';
import { isTauri, tauriBackend } from './backend/tabletBackend';
import { TabletRoot } from './TabletRoot';
import './styles.css';

// Inside the Tauri app the Rust core drives everything; in a plain browser (development,
// screenshots) the app runs on demo data.
ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>{isTauri() ? <TabletRoot backend={tauriBackend} /> : <App />}</React.StrictMode>,
);
