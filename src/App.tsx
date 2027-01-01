import { useState } from 'react';
import { CameraSimulatorView } from './components/CameraSimulatorView';
import { ModesView } from './components/ModesView';
import { OpticsView } from './components/OpticsView';
import { CodeExplorerView } from './components/CodeExplorerView';
import { DeployView } from './components/DeployView';

type NavTab = 'simulator' | 'modes' | 'optics' | 'code' | 'deploy';

export default function App() {
  const [activeTab, setActiveTab] = useState<NavTab>('simulator');

  return (
    <div className="min-h-screen bg-[#0B0D10] text-[#F2F4F7] flex flex-col">
      {/* Strict 3-zone Top Bar Contract */}
      <header className="sticky top-0 z-30 border-b border-white/[0.08] bg-[#0B0D10]/95 backdrop-blur-sm">
        <div className="max-w-7xl mx-auto px-6 h-16 flex items-center justify-between gap-8">
          <a
            href="#simulator"
            onClick={(e) => {
              e.preventDefault();
              setActiveTab('simulator');
            }}
            className="text-lg font-semibold tracking-tight text-neutral-50 whitespace-nowrap shrink-0"
          >
            TucanaCam
          </a>

          <nav className="hidden md:flex items-center gap-7 text-sm font-medium" aria-label="Navigation principale">
            {(
              [
                { id: 'simulator', label: 'Simulateur' },
                { id: 'modes', label: 'Modes' },
                { id: 'optics', label: 'Optique' },
                { id: 'code', label: 'Code Android' },
                { id: 'deploy', label: 'GitHub & Magisk' },
              ] as const
            ).map((item) => {
              const active = activeTab === item.id;
              return (
                <button
                  key={item.id}
                  onClick={() => setActiveTab(item.id)}
                  className={`py-1 transition-colors border-b-2 whitespace-nowrap shrink-0 ${
                    active
                      ? 'border-[#E5A032] text-neutral-50'
                      : 'border-transparent text-neutral-400 hover:text-neutral-100'
                  }`}
                >
                  {item.label}
                </button>
              );
            })}
          </nav>

          <button
            onClick={() => setActiveTab('deploy')}
            className="px-4 py-2 text-xs font-semibold rounded-lg bg-[#E5A032] text-[#0B0D10] hover:bg-[#efae42] transition-colors whitespace-nowrap shrink-0"
          >
            Préparer le build
          </button>
        </div>

        {/* Mobile compact nav */}
        <div className="md:hidden border-t border-white/[0.06] px-4 py-2 flex items-center gap-2 overflow-x-auto">
          {(
            [
              { id: 'simulator', label: 'Simulateur' },
              { id: 'modes', label: 'Modes' },
              { id: 'optics', label: 'Optique' },
              { id: 'code', label: 'Code' },
              { id: 'deploy', label: 'GitHub' },
            ] as const
          ).map((item) => (
            <button
              key={item.id}
              onClick={() => setActiveTab(item.id)}
              className={`px-3 py-1.5 text-xs font-medium rounded-md whitespace-nowrap shrink-0 ${
                activeTab === item.id
                  ? 'bg-[#E5A032] text-[#0B0D10]'
                  : 'text-neutral-300 bg-[#14181F]'
              }`}
            >
              {item.label}
            </button>
          ))}
        </div>
      </header>

      <main className="flex-1 max-w-7xl w-full mx-auto px-6 py-8 md:py-10">
        {activeTab === 'simulator' && <CameraSimulatorView />}
        {activeTab === 'modes' && <ModesView />}
        {activeTab === 'optics' && <OpticsView />}
        {activeTab === 'code' && <CodeExplorerView />}
        {activeTab === 'deploy' && <DeployView />}
      </main>

      <footer className="border-t border-white/[0.06] py-6 px-6">
        <div className="max-w-7xl mx-auto flex flex-col sm:flex-row items-start sm:items-center justify-between gap-2 text-xs text-neutral-500">
          <span>TucanaCam · Projet Kotlin/Camera2 pour Xiaomi Tucana (Mi CC9 Pro / Mi Note 10)</span>
          <span className="font-mono">android-app/ · magisk-module/ · .github/workflows/build-apk.yml</span>
        </div>
      </footer>
    </div>
  );
}
