/// <reference types="vite/client" />

export {};

declare global {
  interface Window {
    MonacoEnvironment?: { getWorker(): Worker };
  }
}
