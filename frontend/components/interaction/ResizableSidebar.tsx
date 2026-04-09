'use client'
import { useCallback, useEffect, useRef, useState } from 'react'

interface ResizableSidebarProps {
  defaultWidth?: number
  minWidth?: number
  maxWidth?: number
  children: React.ReactNode
}

export function ResizableSidebar({
  defaultWidth = 320,
  minWidth = 200,
  maxWidth = 900,
  children,
}: ResizableSidebarProps) {
  const [width, setWidth] = useState(defaultWidth)
  const dragging = useRef(false)
  const startX = useRef(0)
  const startWidth = useRef(0)

  const onMouseDown = useCallback((e: React.MouseEvent) => {
    dragging.current = true
    startX.current = e.clientX
    startWidth.current = width
    e.preventDefault()
  }, [width])

  useEffect(() => {
    const onMove = (e: MouseEvent) => {
      if (!dragging.current) return
      const delta = startX.current - e.clientX   // drag left → bigger
      const next = Math.min(maxWidth, Math.max(minWidth, startWidth.current + delta))
      setWidth(next)
    }
    const onUp = () => { dragging.current = false }
    window.addEventListener('mousemove', onMove)
    window.addEventListener('mouseup', onUp)
    return () => {
      window.removeEventListener('mousemove', onMove)
      window.removeEventListener('mouseup', onUp)
    }
  }, [minWidth, maxWidth])

  return (
    <aside
      className="shrink-0 flex flex-col min-h-0 border-l border-[var(--color-panel-border)] bg-[var(--color-panel)] scroll-dark overflow-y-auto relative"
      style={{ width }}
    >
      {/* drag handle */}
      <div
        className="absolute left-0 top-0 bottom-0 w-1 cursor-col-resize z-10 hover:bg-[var(--c-accent)] transition-colors"
        onMouseDown={onMouseDown}
        style={{ opacity: 0.4 }}
      />
      {children}
    </aside>
  )
}
