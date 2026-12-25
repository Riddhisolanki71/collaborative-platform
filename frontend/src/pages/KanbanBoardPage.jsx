
import { useEffect, useState, useCallback } from 'react';
import { useParams } from 'react-router-dom';
import { api } from '../api/client';
import { useProjectSocket } from '../context/useProjectSocket';
import ProjectTabs from '../components/ProjectTabs';
import TaskCard from '../components/TaskCard';
import TaskFormModal from '../components/TaskFormModal';

const COLUMNS = [
  { key: 'TODO', label: 'To do' },
  { key: 'IN_PROGRESS', label: 'In progress' },
  { key: 'DONE', label: 'Done' },
];

export default function KanbanBoardPage() {
  const { projectId } = useParams();

  const [tasks, setTasks] = useState([]);
  const [error, setError] = useState('');
  const [showCreateModal, setShowCreateModal] = useState(false);
  const [dragOverColumn, setDragOverColumn] = useState(null);

  const loadTasks = useCallback(() => {
    api.get(`/projects/${projectId}/tasks`)
      .then(setTasks)
      .catch((err) => setError(err.message));
  }, [projectId]);

  useEffect(() => {
    loadTasks();
  }, [loadTasks]);

  // Prevent duplicate task entries from API and WebSocket updates.
  useProjectSocket(projectId, (event) => {
    setTasks((current) => {
      switch (event.type) {
        case 'TASK_CREATED': {
          const alreadyExists = current.some(
            (task) => String(task.id) === String(event.payload.id)
          );

          if (alreadyExists) return current;

          return [...current, event.payload];
        }

        case 'TASK_UPDATED':
        case 'TASK_STATUS_CHANGED':
        case 'TASK_ASSIGNED':
          return current.map((task) =>
            String(task.id) === String(event.payload.id)
              ? event.payload
              : task
          );

        case 'TASK_DELETED':
          return current.filter(
            (task) => String(task.id) !== String(event.payload)
          );

        default:
          return current;
      }
    });
  });

  function handleDragStart(e, task) {
    e.dataTransfer.setData(
      'text/plain',
      JSON.stringify({
        id: task.id,
        version: task.version,
        status: task.status,
      })
    );
  }

  async function handleDrop(e, columnKey) {
    e.preventDefault();
    setDragOverColumn(null);

    const data = JSON.parse(e.dataTransfer.getData('text/plain'));

    if (data.status === columnKey) return;

    setTasks((current) =>
      current.map((task) =>
        String(task.id) === String(data.id)
          ? { ...task, status: columnKey }
          : task
      )
    );

    try {
      const updated = await api.patch(
        `/tasks/${data.id}/status`,
        {
          status: columnKey,
          version: data.version,
        }
      );

      setTasks((current) =>
        current.map((task) =>
          String(task.id) === String(updated.id)
            ? updated
            : task
        )
      );
    } catch (err) {
      setError(
        err.status === 409
          ? 'That task changed elsewhere just now - refreshing it for you.'
          : err.message
      );

      loadTasks();
    }
  }

  function handleTaskCreated(task) {
    setTasks((current) => {
      const alreadyExists = current.some(
        (existingTask) =>
          String(existingTask.id) === String(task.id)
      );

      if (alreadyExists) return current;

      return [...current, task];
    });

    setShowCreateModal(false);
  }

  return (
    <div>
      <div className="page-header">
        <div>
          <h1>Board</h1>
          <p className="page-subtitle">
            Drag a card between columns to update its status.
          </p>
        </div>

        <button
          className="btn btn-primary"
          onClick={() => setShowCreateModal(true)}
        >
          New task
        </button>
      </div>

      <ProjectTabs projectId={projectId} />

      {error && <div className="error-banner">{error}</div>}

      <div className="board">
        {COLUMNS.map((col) => {
          const columnTasks = tasks.filter(
            (task) => task.status === col.key
          );

          return (
            <div
              key={col.key}
              className={`board-column${
                dragOverColumn === col.key ? ' drag-over' : ''
              }`}
              onDragOver={(e) => {
                e.preventDefault();
                setDragOverColumn(col.key);
              }}
              onDragLeave={() => setDragOverColumn(null)}
              onDrop={(e) => handleDrop(e, col.key)}
            >
              <div className="board-column-header">
                <span className={`status-dot ${col.key}`} />
                {col.label}
                <span className="column-count">
                  {columnTasks.length}
                </span>
              </div>

              {columnTasks.length === 0 && (
                <div
                  className="empty-state"
                  style={{ padding: '8px 4px' }}
                >
                  No tasks
                </div>
              )}

              {columnTasks.map((task) => (
                <TaskCard
                  key={task.id}
                  task={task}
                  onDragStart={handleDragStart}
                />
              ))}
            </div>
          );
        })}
      </div>

      {showCreateModal && (
        <TaskFormModal
          projectId={projectId}
          onClose={() => setShowCreateModal(false)}
          onCreated={handleTaskCreated}
        />
      )}
    </div>
  );
}
