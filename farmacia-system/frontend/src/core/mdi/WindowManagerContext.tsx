import React, { createContext, useCallback, useContext, useEffect, useReducer } from 'react';
import { useAppShared } from '../context/AppSharedContext';
import { getLauncherModules, getModule } from './moduleRegistry';
import { MdiLayoutMode, MdiSplitState, MdiWindowInstance, OpenModuleOptions } from './types';

interface WindowManagerState {
  windows: MdiWindowInstance[];
  activeWindowId: string | null;
  layoutMode: MdiLayoutMode;
  split: MdiSplitState;
  pendingCloseWindowId: string | null;
  nextCounter: number;
}

type Action =
  | { type: 'OPEN_MODULE'; moduleId: string; options?: OpenModuleOptions }
  | { type: 'FOCUS_WINDOW'; windowId: string }
  | { type: 'MINIMIZE_WINDOW'; windowId: string }
  | { type: 'TOGGLE_MAXIMIZE'; windowId: string }
  | { type: 'REQUEST_CLOSE'; windowId: string }
  | { type: 'FORCE_CLOSE'; windowId: string }
  | { type: 'CANCEL_CLOSE' }
  | { type: 'SET_DIRTY'; windowId: string; isDirty: boolean; dirtyMessage?: string }
  | { type: 'SET_META'; windowId: string; title?: string; subtitle?: string }
  | { type: 'TOGGLE_SPLIT_VIEW'; allowedModuleIds?: string[] }
  | { type: 'ASSIGN_SPLIT_PANE'; windowId: string; pane: 'left' | 'right' }
  | { type: 'SWAP_SPLIT_PANES' }
  | { type: 'SET_SPLIT_RATIO'; ratio: number };

const INITIAL_POS_WINDOW: MdiWindowInstance = {
  id: 'pos-1',
  moduleId: 'pos',
  instanceNumber: 1,
  title: 'POS & Caja #1',
  isDirty: false,
  isMinimized: false,
  isMaximized: false,
  createdAt: Date.now(),
};

const initialState: WindowManagerState = {
  windows: [INITIAL_POS_WINDOW],
  activeWindowId: INITIAL_POS_WINDOW.id,
  layoutMode: 'single',
  split: {
    leftWindowId: null,
    rightWindowId: null,
    ratio: 50,
  },
  pendingCloseWindowId: null,
  nextCounter: 2,
};

function findFallbackVisibleId(windows: MdiWindowInstance[], excludeId?: string): string | null {
  const candidates = windows.filter((w) => w.id !== excludeId && !w.isMinimized);
  return candidates.length > 0 ? candidates[candidates.length - 1].id : null;
}

function createWindowInstance(
  moduleId: string,
  counter: number,
  existing: MdiWindowInstance[],
  options?: OpenModuleOptions,
): MdiWindowInstance {
  const mod = getModule(moduleId);
  const sameModuleInstances = existing.filter((w) => w.moduleId === moduleId);
  const maxInstNum = sameModuleInstances.reduce((acc, w) => Math.max(acc, w.instanceNumber), 0);
  const instanceNumber = maxInstNum + 1;
  const baseTitle = mod ? mod.title : moduleId;
  const computedTitle =
    options?.title ||
    (mod?.allowMultiple ? `${baseTitle} #${instanceNumber}` : baseTitle);

  return {
    id: `${moduleId}-${counter}`,
    moduleId,
    instanceNumber,
    title: computedTitle,
    subtitle: options?.subtitle,
    recordKey: options?.recordKey,
    params: options?.params,
    isDirty: false,
    isMinimized: false,
    isMaximized: false,
    createdAt: Date.now(),
  };
}

function applySplitPlacement(
  state: WindowManagerState,
  windows: MdiWindowInstance[],
  targetId: string,
  pane?: 'left' | 'right',
): { layoutMode: MdiLayoutMode; split: MdiSplitState } {
  if (!pane && state.layoutMode !== 'split') {
    return { layoutMode: state.layoutMode, split: state.split };
  }

  const targetPane: 'left' | 'right' =
    pane ||
    (state.split.rightWindowId === state.activeWindowId ? 'right' : 'left');

  let leftId = state.split.leftWindowId;
  let rightId = state.split.rightWindowId;

  if (targetPane === 'left') {
    if (rightId === targetId) {
      rightId = leftId;
    }
    leftId = targetId;
  } else {
    if (leftId === targetId) {
      leftId = rightId;
    }
    rightId = targetId;
  }

  if (!leftId) {
    leftId = findFallbackVisibleId(windows, rightId ?? undefined);
  }
  if (!rightId) {
    rightId = findFallbackVisibleId(windows, leftId ?? undefined);
  }

  if (leftId && rightId && leftId !== rightId) {
    return {
      layoutMode: 'split',
      split: { ...state.split, leftWindowId: leftId, rightWindowId: rightId },
    };
  }

  return {
    layoutMode: 'single',
    split: { ...state.split, leftWindowId: null, rightWindowId: null },
  };
}

function reducer(state: WindowManagerState, action: Action): WindowManagerState {
  switch (action.type) {
    case 'OPEN_MODULE': {
      const mod = getModule(action.moduleId);
      if (!mod) return state;

      const opts = action.options;
      let targetWin: MdiWindowInstance | undefined;

      // 1. Si viene recordKey (ej. Ficha de Producto), reutilizar si ya esta abierta
      if (opts?.recordKey) {
        targetWin = state.windows.find(
          (w) => w.moduleId === action.moduleId && w.recordKey === opts.recordKey,
        );
      }

      // 2. Si no se fuerza nueva instancia y no es por recordKey, enfocar la existente mas reciente
      if (!targetWin && !opts?.forceNew && !opts?.recordKey) {
        const existingSame = state.windows.filter((w) => w.moduleId === action.moduleId);
        if (existingSame.length > 0) {
          targetWin = existingSame[existingSame.length - 1];
        }
      }

      // 3. Si es una instancia unica (allowMultiple === false) y ya existe
      if (!targetWin && !mod.allowMultiple) {
        targetWin = state.windows.find((w) => w.moduleId === action.moduleId);
      }

      if (targetWin) {
        const focusedId = targetWin.id;
        const updatedWindows = state.windows.map((w) => {
          if (w.id === focusedId) {
            return {
              ...w,
              isMinimized: false,
              params: opts?.params ? { ...w.params, ...opts.params } : w.params,
            };
          }
          return w.isMaximized ? { ...w, isMaximized: false } : w;
        });

        const placement = applySplitPlacement(state, updatedWindows, focusedId, opts?.openInSplit);
        return {
          ...state,
          windows: updatedWindows,
          activeWindowId: focusedId,
          layoutMode: placement.layoutMode,
          split: placement.split,
        };
      }

      // Crear nueva instancia independiente
      const created = createWindowInstance(action.moduleId, state.nextCounter, state.windows, opts);
      const clearedMaxWindows = state.windows.map((w) =>
        w.isMaximized ? { ...w, isMaximized: false } : w,
      );
      const nextWindows = [...clearedMaxWindows, created];
      const placement = applySplitPlacement(state, nextWindows, created.id, opts?.openInSplit);

      return {
        ...state,
        windows: nextWindows,
        activeWindowId: created.id,
        layoutMode: placement.layoutMode,
        split: placement.split,
        nextCounter: state.nextCounter + 1,
      };
    }

    case 'FOCUS_WINDOW': {
      const target = state.windows.find((w) => w.id === action.windowId);
      if (!target) return state;

      const updatedWindows = state.windows.map((w) => {
        if (w.id === action.windowId) {
          return w.isMinimized ? { ...w, isMinimized: false } : w;
        }
        return w.isMaximized ? { ...w, isMaximized: false } : w;
      });

      if (state.layoutMode === 'split') {
        const alreadyInSplit =
          state.split.leftWindowId === action.windowId ||
          state.split.rightWindowId === action.windowId;
        if (alreadyInSplit) {
          return {
            ...state,
            windows: updatedWindows,
            activeWindowId: action.windowId,
          };
        }
        const targetPane: 'left' | 'right' =
          state.split.rightWindowId === state.activeWindowId ? 'right' : 'left';
        const placement = applySplitPlacement(state, updatedWindows, action.windowId, targetPane);
        return {
          ...state,
          windows: updatedWindows,
          activeWindowId: action.windowId,
          layoutMode: placement.layoutMode,
          split: placement.split,
        };
      }

      return {
        ...state,
        windows: updatedWindows,
        activeWindowId: action.windowId,
      };
    }

    case 'MINIMIZE_WINDOW': {
      const updatedWindows = state.windows.map((w) =>
        w.id === action.windowId ? { ...w, isMinimized: true, isMaximized: false } : w,
      );

      let nextLayout = state.layoutMode;
      let nextSplit = { ...state.split };

      if (state.layoutMode === 'split') {
        if (nextSplit.leftWindowId === action.windowId) {
          nextSplit.leftWindowId = findFallbackVisibleId(
            updatedWindows,
            nextSplit.rightWindowId ?? undefined,
          );
        }
        if (nextSplit.rightWindowId === action.windowId) {
          nextSplit.rightWindowId = findFallbackVisibleId(
            updatedWindows,
            nextSplit.leftWindowId ?? undefined,
          );
        }
        if (!nextSplit.leftWindowId || !nextSplit.rightWindowId) {
          nextLayout = 'single';
          nextSplit = { ...nextSplit, leftWindowId: null, rightWindowId: null };
        }
      }

      let nextActive = state.activeWindowId;
      if (nextActive === action.windowId) {
        nextActive =
          nextLayout === 'split'
            ? nextSplit.leftWindowId || nextSplit.rightWindowId
            : findFallbackVisibleId(updatedWindows);
      }

      return {
        ...state,
        windows: updatedWindows,
        activeWindowId: nextActive,
        layoutMode: nextLayout,
        split: nextSplit,
      };
    }

    case 'TOGGLE_MAXIMIZE': {
      const target = state.windows.find((w) => w.id === action.windowId);
      if (!target) return state;
      const nextMax = !target.isMaximized;

      return {
        ...state,
        windows: state.windows.map((w) =>
          w.id === action.windowId
            ? { ...w, isMaximized: nextMax, isMinimized: false }
            : { ...w, isMaximized: false },
        ),
        activeWindowId: action.windowId,
      };
    }

    case 'REQUEST_CLOSE': {
      const target = state.windows.find((w) => w.id === action.windowId);
      if (!target) return state;
      if (target.isDirty) {
        return { ...state, pendingCloseWindowId: action.windowId };
      }
      return reducer(state, { type: 'FORCE_CLOSE', windowId: action.windowId });
    }

    case 'CANCEL_CLOSE': {
      if (state.pendingCloseWindowId === null) return state;
      return { ...state, pendingCloseWindowId: null };
    }

    case 'FORCE_CLOSE': {
      const remaining = state.windows.filter((w) => w.id !== action.windowId);
      let nextLayout = state.layoutMode;
      let nextSplit = { ...state.split };

      if (nextLayout === 'split') {
        if (nextSplit.leftWindowId === action.windowId) {
          nextSplit.leftWindowId = findFallbackVisibleId(
            remaining,
            nextSplit.rightWindowId ?? undefined,
          );
        }
        if (nextSplit.rightWindowId === action.windowId) {
          nextSplit.rightWindowId = findFallbackVisibleId(
            remaining,
            nextSplit.leftWindowId ?? undefined,
          );
        }
        if (!nextSplit.leftWindowId || !nextSplit.rightWindowId) {
          nextLayout = 'single';
          nextSplit = { ...nextSplit, leftWindowId: null, rightWindowId: null };
        }
      }

      let nextActive = state.activeWindowId;
      if (nextActive === action.windowId) {
        nextActive =
          nextLayout === 'split'
            ? nextSplit.leftWindowId || nextSplit.rightWindowId
            : findFallbackVisibleId(remaining);
      }

      return {
        ...state,
        windows: remaining,
        activeWindowId: nextActive,
        layoutMode: nextLayout,
        split: nextSplit,
        pendingCloseWindowId:
          state.pendingCloseWindowId === action.windowId ? null : state.pendingCloseWindowId,
      };
    }

    case 'SET_DIRTY': {
      const idx = state.windows.findIndex((w) => w.id === action.windowId);
      if (idx < 0) return state;
      const cur = state.windows[idx];
      if (cur.isDirty === action.isDirty && cur.dirtyMessage === action.dirtyMessage) {
        return state;
      }
      const nextWindows = [...state.windows];
      nextWindows[idx] = {
        ...cur,
        isDirty: action.isDirty,
        dirtyMessage: action.dirtyMessage,
      };
      return { ...state, windows: nextWindows };
    }

    case 'SET_META': {
      const idx = state.windows.findIndex((w) => w.id === action.windowId);
      if (idx < 0) return state;
      const cur = state.windows[idx];
      const nextTitle = action.title !== undefined ? action.title : cur.title;
      const nextSub = action.subtitle !== undefined ? action.subtitle : cur.subtitle;
      if (cur.title === nextTitle && cur.subtitle === nextSub) {
        return state;
      }
      const nextWindows = [...state.windows];
      nextWindows[idx] = { ...cur, title: nextTitle, subtitle: nextSub };
      return { ...state, windows: nextWindows };
    }

    case 'TOGGLE_SPLIT_VIEW': {
      if (state.layoutMode === 'split') {
        return {
          ...state,
          layoutMode: 'single',
          split: { ...state.split, leftWindowId: null, rightWindowId: null },
        };
      }

      const visible = state.windows.filter((w) => !w.isMinimized);
      let nextWindows = state.windows.map((w) =>
        w.isMaximized ? { ...w, isMaximized: false } : w,
      );
      let nextCounter = state.nextCounter;

      let leftId =
        state.activeWindowId && visible.some((w) => w.id === state.activeWindowId)
          ? state.activeWindowId
          : visible[0]?.id ?? null;

      if (!leftId) {
        const firstAllowedId = action.allowedModuleIds?.[0] || 'settings';
        const firstWin = createWindowInstance(firstAllowedId, nextCounter, nextWindows);
        nextWindows = [...nextWindows, firstWin];
        nextCounter += 1;
        leftId = firstWin.id;
      }

      let rightId = visible.find((w) => w.id !== leftId)?.id ?? null;
      if (!rightId) {
        const leftWin = nextWindows.find((w) => w.id === leftId);
        const preferred = leftWin?.moduleId === 'reports' ? 'catalog' : 'reports';
        const allowed = action.allowedModuleIds ?? [];
        const companionModule =
          allowed.includes(preferred)
            ? preferred
            : allowed.find((id) => id !== leftWin?.moduleId) ?? null;

        if (companionModule) {
          const existingCompanion = nextWindows.find(
            (w) => w.id !== leftId && w.moduleId === companionModule,
          );
          if (existingCompanion) {
            nextWindows = nextWindows.map((w) =>
              w.id === existingCompanion.id ? { ...w, isMinimized: false } : w,
            );
            rightId = existingCompanion.id;
          } else {
            const secondWin = createWindowInstance(companionModule, nextCounter, nextWindows);
            nextWindows = [...nextWindows, secondWin];
            nextCounter += 1;
            rightId = secondWin.id;
          }
        }
      }

      return {
        ...state,
        windows: nextWindows,
        activeWindowId: leftId,
        layoutMode: 'split',
        split: { ...state.split, leftWindowId: leftId, rightWindowId: rightId },
        nextCounter,
      };
    }

    case 'ASSIGN_SPLIT_PANE': {
      const target = state.windows.find((w) => w.id === action.windowId);
      if (!target) return state;

      const updatedWindows = state.windows.map((w) => {
        if (w.id === action.windowId) {
          return { ...w, isMinimized: false, isMaximized: false };
        }
        return w.isMaximized ? { ...w, isMaximized: false } : w;
      });

      const placement = applySplitPlacement(state, updatedWindows, action.windowId, action.pane);
      return {
        ...state,
        windows: updatedWindows,
        activeWindowId: action.windowId,
        layoutMode: placement.layoutMode,
        split: placement.split,
      };
    }

    case 'SWAP_SPLIT_PANES': {
      if (state.layoutMode !== 'split') return state;
      return {
        ...state,
        split: {
          ...state.split,
          leftWindowId: state.split.rightWindowId,
          rightWindowId: state.split.leftWindowId,
        },
      };
    }

    case 'SET_SPLIT_RATIO': {
      const clamped = Math.min(75, Math.max(25, action.ratio));
      if (clamped === state.split.ratio) return state;
      return { ...state, split: { ...state.split, ratio: clamped } };
    }

    default:
      return state;
  }
}

interface WindowManagerContextValue {
  windows: MdiWindowInstance[];
  activeWindowId: string | null;
  layoutMode: MdiLayoutMode;
  split: MdiSplitState;
  pendingCloseWindow: MdiWindowInstance | null;
  openModule: (moduleId: string, options?: OpenModuleOptions) => void;
  focusWindow: (windowId: string) => void;
  minimizeWindow: (windowId: string) => void;
  toggleMaximizeWindow: (windowId: string) => void;
  requestCloseWindow: (windowId: string) => void;
  forceCloseWindow: (windowId: string) => void;
  cancelCloseWindow: () => void;
  setWindowDirty: (windowId: string, isDirty: boolean, dirtyMessage?: string) => void;
  setWindowMeta: (windowId: string, meta: { title?: string; subtitle?: string }) => void;
  toggleSplitView: () => void;
  assignToSplitPane: (windowId: string, pane: 'left' | 'right') => void;
  swapSplitPanes: () => void;
  setSplitRatio: (ratio: number) => void;
}

const WindowManagerContext = createContext<WindowManagerContextValue | null>(null);

function buildInitialState(hasAnyPermission: (perms?: string[]) => boolean): WindowManagerState {
  const allowedLaunchers = getLauncherModules().filter((m) =>
    hasAnyPermission(m.requiredAnyPermissions),
  );
  const firstMod = allowedLaunchers[0] || getModule('settings');
  if (!firstMod) {
    return {
      ...initialState,
      windows: [],
      activeWindowId: null,
      nextCounter: 1,
    };
  }
  const firstWin = createWindowInstance(firstMod.id, 1, []);
  return {
    ...initialState,
    windows: [firstWin],
    activeWindowId: firstWin.id,
    nextCounter: 2,
  };
}

export function WindowManagerProvider({ children }: { children: React.ReactNode }) {
  const { hasAnyPermission, notify } = useAppShared();
  const [state, dispatch] = useReducer(reducer, hasAnyPermission, buildInitialState);

  const openModule = useCallback(
    (moduleId: string, options?: OpenModuleOptions) => {
      const mod = getModule(moduleId);
      if (!mod) return;
      if (!hasAnyPermission(mod.requiredAnyPermissions)) {
        notify('err', `No tiene permiso para acceder al módulo ${mod.title}.`);
        return;
      }
      dispatch({ type: 'OPEN_MODULE', moduleId, options });
    },
    [hasAnyPermission, notify],
  );

  const focusWindow = useCallback((windowId: string) => {
    dispatch({ type: 'FOCUS_WINDOW', windowId });
  }, []);

  const minimizeWindow = useCallback((windowId: string) => {
    dispatch({ type: 'MINIMIZE_WINDOW', windowId });
  }, []);

  const toggleMaximizeWindow = useCallback((windowId: string) => {
    dispatch({ type: 'TOGGLE_MAXIMIZE', windowId });
  }, []);

  const requestCloseWindow = useCallback((windowId: string) => {
    dispatch({ type: 'REQUEST_CLOSE', windowId });
  }, []);

  const forceCloseWindow = useCallback((windowId: string) => {
    dispatch({ type: 'FORCE_CLOSE', windowId });
  }, []);

  const cancelCloseWindow = useCallback(() => {
    dispatch({ type: 'CANCEL_CLOSE' });
  }, []);

  const setWindowDirty = useCallback((windowId: string, isDirty: boolean, dirtyMessage?: string) => {
    dispatch({ type: 'SET_DIRTY', windowId, isDirty, dirtyMessage });
  }, []);

  const setWindowMeta = useCallback(
    (windowId: string, meta: { title?: string; subtitle?: string }) => {
      dispatch({ type: 'SET_META', windowId, title: meta.title, subtitle: meta.subtitle });
    },
    [],
  );

  const toggleSplitView = useCallback(() => {
    const allowedModuleIds = getLauncherModules()
      .filter((m) => hasAnyPermission(m.requiredAnyPermissions))
      .map((m) => m.id);
    dispatch({ type: 'TOGGLE_SPLIT_VIEW', allowedModuleIds });
  }, [hasAnyPermission]);

  const assignToSplitPane = useCallback((windowId: string, pane: 'left' | 'right') => {
    dispatch({ type: 'ASSIGN_SPLIT_PANE', windowId, pane });
  }, []);

  const swapSplitPanes = useCallback(() => {
    dispatch({ type: 'SWAP_SPLIT_PANES' });
  }, []);

  const setSplitRatio = useCallback((ratio: number) => {
    dispatch({ type: 'SET_SPLIT_RATIO', ratio });
  }, []);

  // Proteger cierre o recarga de pestaña del navegador si hay ventanas con cambios sin guardar
  const hasAnyDirty = state.windows.some((w) => w.isDirty);
  useEffect(() => {
    if (!hasAnyDirty) return;
    const handleBeforeUnload = (e: BeforeUnloadEvent) => {
      e.preventDefault();
      e.returnValue = '';
    };
    window.addEventListener('beforeunload', handleBeforeUnload);
    return () => window.removeEventListener('beforeunload', handleBeforeUnload);
  }, [hasAnyDirty]);

  // Atajos globales del administrador MDI (Alt+1..9 módulos permitidos, Alt+S Split, Alt+W Cerrar, Alt+M Minimizar)
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if (!e.altKey || e.ctrlKey) return;
      const lower = e.key.toLowerCase();

      if (lower === 's') {
        e.preventDefault();
        toggleSplitView();
        return;
      }
      if (lower === 'w' && state.activeWindowId) {
        e.preventDefault();
        requestCloseWindow(state.activeWindowId);
        return;
      }
      if (lower === 'm' && state.activeWindowId) {
        e.preventDefault();
        minimizeWindow(state.activeWindowId);
        return;
      }

      const num = Number(e.key);
      if (num >= 1 && num <= 9) {
        const launchers = getLauncherModules().filter((m) =>
          hasAnyPermission(m.requiredAnyPermissions),
        );
        const mod = launchers[num - 1];
        if (mod) {
          e.preventDefault();
          openModule(mod.id);
        }
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [state.activeWindowId, toggleSplitView, requestCloseWindow, minimizeWindow, openModule, hasAnyPermission]);

  const pendingCloseWindow =
    state.pendingCloseWindowId !== null
      ? state.windows.find((w) => w.id === state.pendingCloseWindowId) ?? null
      : null;

  return (
    <WindowManagerContext.Provider
      value={{
        windows: state.windows,
        activeWindowId: state.activeWindowId,
        layoutMode: state.layoutMode,
        split: state.split,
        pendingCloseWindow,
        openModule,
        focusWindow,
        minimizeWindow,
        toggleMaximizeWindow,
        requestCloseWindow,
        forceCloseWindow,
        cancelCloseWindow,
        setWindowDirty,
        setWindowMeta,
        toggleSplitView,
        assignToSplitPane,
        swapSplitPanes,
        setSplitRatio,
      }}
    >
      {children}
    </WindowManagerContext.Provider>
  );
}

export function useWindowManager(): WindowManagerContextValue {
  const ctx = useContext(WindowManagerContext);
  if (!ctx) {
    throw new Error('useWindowManager debe usarse dentro de WindowManagerProvider');
  }
  return ctx;
}

export function useMdiWindow(windowId: string) {
  const { setWindowDirty, setWindowMeta, openModule, requestCloseWindow } = useWindowManager();

  const setDirty = useCallback(
    (isDirty: boolean, dirtyMessage?: string) => {
      setWindowDirty(windowId, isDirty, dirtyMessage);
    },
    [windowId, setWindowDirty],
  );

  const setMeta = useCallback(
    (meta: { title?: string; subtitle?: string }) => {
      setWindowMeta(windowId, meta);
    },
    [windowId, setWindowMeta],
  );

  return { setDirty, setMeta, openModule, closeSelf: () => requestCloseWindow(windowId) };
}
