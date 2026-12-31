import { useState } from 'react';
import { ChevronRight, ShieldCheck, AlertTriangle } from 'lucide-react';
import { CAMERA_MODES, type CameraModeSpec } from '../utils/tucanaOptics';

type ModeFilter = 'all' | 'hal-fallback' | 'public-ready';

export function ModesView() {
  const [filter, setFilter] = useState<ModeFilter>('all');
  const [selectedId, setSelectedId] = useState<string>(CAMERA_MODES[0].id);

  const visibleModes = CAMERA_MODES.filter((m) =>
    filter === 'all' ? true : m.category === filter
  );
  const activeMode: CameraModeSpec =
    visibleModes.find((m) => m.id === selectedId) ?? visibleModes[0] ?? CAMERA_MODES[0];

  return (
    <section className="space-y-8" aria-label="Modes caméra et stratégie de repli">
      <div className="flex flex-col gap-4 md:flex-row md:items-end md:justify-between border-b border-white/[0.08] pb-6">
        <div className="max-w-2xl">
          <h1 className="text-3xl font-semibold tracking-tight text-neutral-100 [text-wrap:balance]">
            Modes caméra avec repli sécurisé
          </h1>
          <p className="mt-2 text-sm leading-relaxed text-neutral-400">
            Chaque mode tente d’abord la session MIUI/CamX correspondante sur votre Tucana, puis bascule automatiquement sur un moteur public ou logiciel si la HAL refuse le tag ou le type de session.
          </p>
        </div>

        <div
          className="inline-flex items-center gap-1 rounded-lg bg-[#14181F] p-1 border border-white/[0.08] self-start md:self-auto"
          role="tablist"
          aria-label="Filtrer les modes"
        >
          {(
            [
              { id: 'all', label: 'Tous (9)' },
              { id: 'hal-fallback', label: 'HAL + repli (5)' },
              { id: 'public-ready', label: 'Prêt public (4)' },
            ] as const
          ).map((tab) => {
            const active = filter === tab.id;
            return (
              <button
                key={tab.id}
                role="tab"
                aria-selected={active}
                onClick={() => {
                  setFilter(tab.id);
                  const nextFirst = CAMERA_MODES.find((m) =>
                    tab.id === 'all' ? true : m.category === tab.id
                  );
                  if (nextFirst) setSelectedId(nextFirst.id);
                }}
                className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 ${
                  active
                    ? 'bg-[#E5A032] text-[#0B0D10]'
                    : 'text-neutral-300 hover:text-white hover:bg-white/[0.05]'
                }`}
              >
                {tab.label}
              </button>
            );
          })}
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-8 items-start">
        {/* Left index table */}
        <div className="lg:col-span-5 divide-y divide-white/[0.07] border-t border-b border-white/[0.08]">
          {visibleModes.map((mode) => {
            const isSelected = activeMode.id === mode.id;
            const isPublic = mode.verificationStatus === 'Fiable en public';
            return (
              <button
                key={mode.id}
                onClick={() => setSelectedId(mode.id)}
                className={`w-full text-left px-4 py-3.5 transition-colors flex items-center justify-between gap-4 ${
                  isSelected
                    ? 'bg-[#171C24] text-neutral-50'
                    : 'bg-transparent text-neutral-300 hover:bg-[#12161C]'
                }`}
              >
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <span className={`text-sm font-medium truncate ${isSelected ? 'text-[#E5A032]' : 'text-neutral-100'}`}>
                      {mode.name}
                    </span>
                  </div>
                  <div className="mt-0.5 text-xs text-neutral-400 flex items-center gap-1.5 font-mono tabular-nums">
                    <span>Session {mode.sessionType}</span>
                    <span aria-hidden="true">·</span>
                    <span className={isPublic ? 'text-emerald-400' : 'text-amber-400'}>
                      {mode.verificationStatus}
                    </span>
                  </div>
                </div>
                <ChevronRight
                  className={`w-4 h-4 shrink-0 transition-transform ${
                    isSelected ? 'text-[#E5A032] translate-x-0.5' : 'text-neutral-600'
                  }`}
                />
              </button>
            );
          })}
        </div>

        {/* Right detail panel */}
        <div className="lg:col-span-7 bg-[#12161C] border border-white/[0.08] rounded-xl p-6 space-y-6">
          <div className="flex flex-col sm:flex-row sm:items-start sm:justify-between gap-3 border-b border-white/[0.07] pb-5">
            <div>
              <p className="text-xs text-neutral-400 font-mono tabular-nums">
                ID cible : {activeMode.deviceId} · {activeMode.sessionName} ({activeMode.sessionType})
              </p>
              <h2 className="mt-1 text-2xl font-semibold text-neutral-100">
                {activeMode.name}
              </h2>
            </div>
            <div
              className={`inline-flex items-center gap-1.5 text-xs font-medium shrink-0 ${
                activeMode.verificationStatus === 'Fiable en public'
                  ? 'text-emerald-400'
                  : 'text-amber-400'
              }`}
            >
              {activeMode.verificationStatus === 'Fiable en public' ? (
                <ShieldCheck className="w-4 h-4" />
              ) : (
                <AlertTriangle className="w-4 h-4" />
              )}
              <span>{activeMode.verificationStatus}</span>
            </div>
          </div>

          <p className="text-sm leading-relaxed text-neutral-300">
            {activeMode.summary}
          </p>

          <div className="grid grid-cols-1 md:grid-cols-2 gap-6 pt-2">
            <div>
              <h3 className="text-xs font-semibold text-neutral-400 mb-2">
                Repli public intégré
              </h3>
              <p className="text-sm leading-relaxed text-neutral-200">
                {activeMode.publicFallback}
              </p>
            </div>
            <div>
              <h3 className="text-xs font-semibold text-neutral-400 mb-2">
                Protection anti-crash
              </h3>
              <p className="text-sm leading-relaxed text-neutral-200">
                {activeMode.crashGuard}
              </p>
            </div>
          </div>

          <div className="border-t border-white/[0.07] pt-5">
            <h3 className="text-xs font-semibold text-neutral-400 mb-3">
              Vendor tags tentés en mode privilégié
            </h3>
            <ul className="space-y-1.5 font-mono text-xs text-neutral-200">
              {activeMode.halTags.map((tag) => (
                <li key={tag} className="truncate text-[#E5A032]">
                  {tag}
                </li>
              ))}
            </ul>
          </div>
        </div>
      </div>
    </section>
  );
}
