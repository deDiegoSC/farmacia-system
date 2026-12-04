import React from 'react';
import { LucideIcon } from 'lucide-react';

export type MdiCategory = 'Ventas' | 'Almacén' | 'Catálogo' | 'Reportes' | 'Administración';

export interface MdiModuleProps {
  windowId: string;
  isActive: boolean;
  isVisible: boolean;
  params?: Record<string, any>;
}

export interface MdiModuleDefinition {
  id: string;
  title: string;
  shortTitle: string;
  description: string;
  category: MdiCategory;
  icon: LucideIcon;
  allowMultiple: boolean;
  hiddenFromLauncher?: boolean;
  shortcut?: string;
  requiredAnyPermissions?: string[];
  component: React.ComponentType<MdiModuleProps>;
}

export interface MdiWindowInstance {
  id: string;
  moduleId: string;
  instanceNumber: number;
  title: string;
  subtitle?: string;
  recordKey?: string;
  params?: Record<string, any>;
  isDirty: boolean;
  dirtyMessage?: string;
  isMinimized: boolean;
  isMaximized: boolean;
  createdAt: number;
}

export type MdiLayoutMode = 'single' | 'split';

export interface MdiSplitState {
  leftWindowId: string | null;
  rightWindowId: string | null;
  ratio: number;
}

export interface OpenModuleOptions {
  forceNew?: boolean;
  title?: string;
  subtitle?: string;
  recordKey?: string;
  params?: Record<string, any>;
  openInSplit?: 'left' | 'right';
}
