/*
 * Material You NewTab
 * Copyright (c) 2023-2025 XengShi
 * Licensed under the GNU General Public License v3.0 (GPL-3.0)
 * You should have received a copy of the GNU General Public License along with this program.
 * If not, see <https://www.gnu.org/licenses/>.
 *
 * Changed for Mack Web Browser (2026): the page no longer keeps a list of its own. The list is the browser's, one per profile, and it is
 * the same list the Classic Start Page draws. This script only draws the state the browser sends and sends back a wish (add, edit, done,
 * pin, delete, reorder, clear, undo); what is stored is decided by the browser. Nothing is removed by the calendar any more: completed
 * tasks leave with "Clear completed" (pinned ones stay), and the last delete or clear can be undone.
 */

// ----------------------------------- To Do List ----------------------------------------
(function () {
    "use strict";
    var todoContainer = document.getElementById("todoContainer");
    var todoListCont = document.getElementById("todoListCont");
    var todoulList = document.getElementById("todoullist");
    var todoAdd = document.getElementById("todoAdd");
    var todoInput = document.getElementById("todoInput");
    if (!todoContainer || !todoulList || !todoAdd || !todoInput) return;

    var send = window.mackdexSend || function () {};
    var _t = window._t || function (s) { return s; }, _f = window._f || function (s) { return s; };   // mack-words.js
    var ID = /^t[0-9]{1,15}$/;                 // the only shape of id the browser hands out; anything else is never sent back
    var MAX_TEXT = 200, UNDO_MS = 8000;
    var T = null;                              // the last state from the browser: the only source of what is drawn
    var drawn = "";                            // what is on screen, so an unchanged state redraws nothing
    var editing = null, sorting = false, quietUntil = 0, undoTimer = 0, undoSeen = 0;

    // ---- the extra rows of the panel: what is left, Undo, Reorder, Clear completed, and a line for anything the user must know ----
    function el(tag, id, text) { var e = document.createElement(tag); if (id) e.id = id; if (text != null) e.textContent = text; return e; }
    function button(id, text) { var b = el("button", id, text); b.type = "button"; return b; }
    var note = el("p", "todoNote"); note.hidden = true; note.setAttribute("role", "status");
    var empty = el("p", "todoEmpty", _t("Nothing to do. Add a task above. Your list is kept on this device, for this profile, and is the same on both Start Pages.")); empty.hidden = true;
    var foot = el("div", "todoFoot"); foot.hidden = true;
    var leftEl = el("span", "todoLeft"), undoBtn = button("todoUndo", _t("Undo")), sortBtn = button("todoSort", _t("Reorder")), clearBtn = button("todoClear", _t("Clear completed"));
    foot.appendChild(leftEl); foot.appendChild(undoBtn); foot.appendChild(sortBtn); foot.appendChild(clearBtn);
    todoContainer.insertBefore(note, todoulList); todoContainer.appendChild(empty); todoContainer.appendChild(foot);
    todoInput.maxLength = MAX_TEXT;
    var remRow = el("p", "todoRem"), remText = el("span"), remBtn = button("todoRemBtn"); remRow.hidden = true;
    var remOff = button("todoRemOff", _t("Turn off")); remOff.hidden = true;
    remRow.appendChild(remText); remRow.appendChild(remBtn); remRow.appendChild(remOff); todoContainer.appendChild(remRow);
    remOff.addEventListener("click", function () { send("todo:remind:0"); });
    remBtn.addEventListener("click", function () { send(remBtn.getAttribute("data-wish")); });
    function remDraw() {
        var r = T.rem; remRow.hidden = !T.available || !r; if (remRow.hidden) return;
        var bad = r.on && r.blocked && T.items.some(function (x) { return !x.done && x.due; });
        var late = r.on && !bad && !r.exact;
        remText.textContent = bad ? _t("Android is not showing Mack\u2019s reminders.") : late ? _t("Reminders may arrive a few minutes late.") : r.on ? _t("Deadline reminders are on.") : _t("Deadline reminders are off.");
        remBtn.textContent = bad ? _t("Allow") : late ? _t("Allow exact time") : r.on ? _t("Turn off") : _t("Turn on");
        remBtn.setAttribute("data-wish", bad ? "todo:remindfix" : late ? "todo:remindexact" : "todo:remind:" + (r.on ? 0 : 1));
        remOff.hidden = !late;
    }

    // ---- deadlines (todo-due.js): a button beside the add field, and the chosen deadline under it until the task is added
    var Due = window.TodoDue, addDue = "";
    var dueBtn = button("todoDueAdd"), pickRow = el("p", "todoPick"), pickText = el("span"), pickX = button("todoDueClear", _t("Remove"));
    dueBtn.setAttribute("aria-haspopup", "dialog"); pickX.setAttribute("aria-label", _t("Remove the deadline")); pickRow.hidden = true;
    pickRow.appendChild(pickText); pickRow.appendChild(pickX);
    if (todoAdd.parentNode && todoAdd.parentNode.parentNode) {
        var addRow = todoAdd.parentNode.parentNode; addRow.insertBefore(dueBtn, todoAdd.parentNode); todoContainer.insertBefore(pickRow, addRow.nextSibling);
    }
    function addDraw() {
        var l = Due.line(addDue, new Date()); pickRow.hidden = !l; dueBtn.className = l ? "set" : "";
        dueBtn.setAttribute("aria-label", l ? _f("Change the deadline: %1$s", l.text) : _t("Add a deadline"));
        if (l) { pickText.textContent = l.text; pickText.className = l.late ? "late" : ""; }
    }
    dueBtn.addEventListener("click", function () { Due.ask({ value: addDue, done: function (v) { addDue = v; addDraw(); }, closed: function () { todoInput.focus(); } }); });
    pickX.addEventListener("click", function () { addDue = ""; addDraw(); todoInput.focus(); });
    addDraw();

    // ---- the tasks this page used to keep in its own storage: handed to the browser once, merged there, never read as the list again ----
    var LEGACY = "todoList", BACKUP = "mackdexTodoLegacy", MAX_BATCH = 150, MAX_RAW = 2000;
    var asked = null;                          // the hand-over that is waiting for its answer
    var waiting = 0, shortened = 0;            // tasks that did not fit yet, and titles the browser had to shorten
    var rounds = 0, MAX_ROUNDS = 8;            // a hand-over is a few messages at most; it can never become a loop
    function readLegacy() {
        var raw; try { raw = localStorage.getItem(LEGACY); } catch (e) { return null; }   // storage blocked: there is nothing to move
        var items = [], o = null;
        if (raw !== null) { try { o = JSON.parse(raw); } catch (e) { o = null; } }
        if (o && typeof o === "object" && !Array.isArray(o)) Object.keys(o).forEach(function (id) {
            var v = o[id]; if (v && typeof v === "object" && typeof v.title === "string") items.push({ id: String(id), title: v.title, done: v.status === "completed", pinned: v.pinned === true });
        });
        return { raw: raw, items: items };
    }
    // The page's old list is never thrown away: the first copy taken stays in the page's storage, untouched, whatever happens next.
    function keepBackup(raw) {
        try { if (localStorage.getItem(BACKUP) === null) localStorage.setItem(BACKUP, raw); return localStorage.getItem(BACKUP) !== null; } catch (e) { return false; }
    }
    function settle(raw, rest) {
        if (raw === null) return;
        if (!keepBackup(raw)) return;          // no backup, no change: the old list stays where it is
        try {
            if (rest.length) { var o = {}; rest.forEach(function (x) { o[x.id] = { title: x.title, status: x.done ? "completed" : "pending", pinned: x.pinned }; }); localStorage.setItem(LEGACY, JSON.stringify(o)); }
            else localStorage.removeItem(LEGACY);
        } catch (e) { /* storage blocked: the browser has already merged what fitted, and merging again adds nothing twice */ }
    }
    function migrate() {
        if (!T || !T.available || asked) return;   // a Guest session and a private tab have no list: their storage is left alone
        var L = readLegacy(); if (!L) return;
        if (T.imported) { settle(L.raw, []); return; }   // this profile's move is finished: an old copy is only put aside
        if (waiting && T.full) return;             // still no room: ask again when there is
        if (rounds >= MAX_ROUNDS) return;          // the rest is offered again the next time the page opens
        rounds++; asked = L;
        send("todo:import:" + JSON.stringify({
            items: L.items.slice(0, MAX_BATCH).map(function (x) { return { id: x.id.slice(0, 32), title: x.title.slice(0, MAX_RAW + 1), done: x.done, pinned: x.pinned }; }),
            more: L.items.length > MAX_BATCH
        }));
    }
    function migrated(imp) {
        var L = asked; asked = null; if (!L || !imp || typeof imp !== "object") return;
        var keep = {}; (Array.isArray(imp.left) ? imp.left : []).forEach(function (i) { if (typeof i === "number" && i >= 0 && i < MAX_BATCH) keep[i] = true; });
        var rest = imp.done === true ? [] : L.items.filter(function (x, i) { return keep[i] === true || i >= MAX_BATCH; });
        settle(L.raw, rest);
        waiting = rest.length; if (imp.cut > 0) shortened += imp.cut;
    }

    // ---- state in ----
    function clean(todo) {
        var items = [];
        (Array.isArray(todo.items) ? todo.items : []).forEach(function (x) {
            if (x && typeof x.id === "string" && ID.test(x.id) && typeof x.text === "string") items.push({ id: x.id, text: x.text, done: x.done === true, pinned: x.pinned === true, due: Due.valid(x.due) ? x.due : "" });
        });
        return { available: todo.available === true, items: items, max: todo.max > 0 ? todo.max : 100, full: todo.full === true, undo: todo.undo > 0 ? todo.undo : 0, imported: todo.imported === true,
            rem: todo.rem ? { on: todo.rem.on === true, blocked: todo.rem.blocked === true, exact: todo.rem.exact !== false } : null };
    }
    function apply(todo, imp) {
        if (!todo || typeof todo !== "object") return;
        var was = T ? T.available : null;
        T = clean(todo);
        if (imp) migrated(imp);
        migrate();
        window.mdxTodo = { available: T.available, left: T.items.filter(function (x) { return !x.done; }).length };
        if (was !== T.available) { try { document.dispatchEvent(new CustomEvent("mdx:todo")); } catch (e) { /* the button follows at the next state */ } }
        if (T.undo !== undoSeen) {             // the Undo offer is the browser's; this page only lets it run out
            undoSeen = T.undo; clearTimeout(undoTimer);
            if (T.undo) undoTimer = setTimeout(function () { send("todo:forget"); }, UNDO_MS);
        }
        draw();
    }
    if (window.mackdexOn) window.mackdexOn(function (m) {
        if (m.type === "todo") apply(m.todo, m.imp);                                 // the answer to a wish, or a change made in another tab or on the Classic page
        else if ((m.type === "my" || m.type === "newtab") && m.todo) apply(m.todo);    // the full state of the page
    });

    // ---- drawing: task text only ever goes in as text ----
    function act(cls, label, text) {
        var s = document.createElement("span"); s.className = cls; s.setAttribute("role", "button"); s.setAttribute("tabindex", "0"); s.setAttribute("aria-label", label);
        if (text) s.textContent = text; return s;
    }
    function dueLine(l) { var s = el("small", null, l.text); s.className = "tododue" + (l.late ? " late" : l.soon ? " soon" : ""); return s; }
    function rowOf(x, i, n) {
        var li = document.createElement("li");
        li.className = "todolistitem" + (x.done ? " checked" : "") + (x.pinned ? " pinned" : "") + (sorting ? " sorting" : "");
        li.setAttribute("data-todoitem", x.id); li.setAttribute("tabindex", "0");
        li.appendChild(document.createTextNode(x.text));
        var l = Due.line(x.due, new Date(), x.done);
        if (l) { li.className += " hasdue"; li.appendChild(dueLine(l)); }
        if (sorting) {
            var up = act("todoupbtn", _f("Move up: %1$s", x.text), "\u2191"), down = act("tododownbtn", _f("Move down: %1$s", x.text), "\u2193");
            if (i === 0) up.setAttribute("aria-disabled", "true"); if (i === n - 1) down.setAttribute("aria-disabled", "true");
            li.appendChild(up); li.appendChild(down);
        } else {
            li.appendChild(act("todoeditbtn", _f("Edit: %1$s", x.text)));
            li.appendChild(act("todoremovebtn", _f("Delete: %1$s", x.text), "\u00d7"));
            li.appendChild(act("todopinbtn", _f(x.pinned ? "Unpin: %1$s" : "Pin: %1$s", x.text)));
            li.appendChild(act("tododuebtn", _f(l ? "Change the deadline: %1$s" : "Add a deadline: %1$s", x.text)));   // shown while the row is edited
        }
        return li;
    }
    function notes() {
        var lines = [];
        if (!T.available) lines.push(_t("To-Do is not kept in a Guest session or a private tab."));
        else {
            if (T.full) lines.push(_f("The list is full (%1$s tasks). Complete or delete one to add more.", T.max));
            if (waiting) lines.push(_f(waiting === 1 ? "%1$s older task is waiting for room and will be added as soon as there is some." : "%1$s older tasks are waiting for room and will be added as soon as there is some.", waiting));
            if (shortened) lines.push(_f(shortened === 1 ? "%1$s task was shortened to %2$s characters." : "%1$s tasks were shortened to %2$s characters.", shortened, MAX_TEXT));
        }
        return lines;
    }
    function draw() {
        if (!T) return;
        if (editing && T.items.some(function (x) { return x.id === editing; })) return;   // never redraw under an open edit; it is drawn when the edit ends
        editing = null;
        if (sorting && T.items.length < 2) sorting = false;
        var lines = notes(), sig = JSON.stringify([T, sorting, lines, Due.stamp(T.items, new Date())]);
        if (sig === drawn) return; drawn = sig;
        var frag = document.createDocumentFragment(), n = T.items.length, open = 0, clearable = 0;
        T.items.forEach(function (x, i) { frag.appendChild(rowOf(x, i, n)); if (!x.done) open++; else if (!x.pinned) clearable++; });
        todoulList.textContent = ""; todoulList.appendChild(frag);
        note.textContent = ""; lines.forEach(function (l) { note.appendChild(el("span", null, l)); }); note.hidden = !lines.length;
        empty.hidden = !T.available || n > 0;
        foot.hidden = !T.available || (n === 0 && !T.undo);
        var urgent = Due.summary(T.items, new Date());
        leftEl.textContent = n ? (open ? _f("%1$s left", open) : _t("All done")) + (urgent ? " \u00b7 " + urgent : "") : "";
        undoBtn.hidden = !T.undo; undoBtn.textContent = T.undo > 1 ? _t("Undo") + " (" + T.undo + ")" : _t("Undo");
        sortBtn.hidden = n < 2; sortBtn.textContent = sorting ? _t("Done reordering") : _t("Reorder"); sortBtn.setAttribute("aria-pressed", String(sorting));
        clearBtn.hidden = !clearable || sorting;
        remDraw();
        todoInput.disabled = !T.available; todoAdd.disabled = !T.available; dueBtn.disabled = !T.available || T.full;
    }

    // ---- wishes out ----
    function find(id) { return T ? T.items.filter(function (x) { return x.id === id; })[0] : null; }
    function wish(verb, id, rest) { if (T && T.available && ID.test(id) && find(id)) send("todo:" + verb + ":" + id + (rest == null ? "" : ":" + rest)); }
    function addtodoItem() {
        var text = todoInput.value.trim();
        if (text === "" || !T || !T.available) return;
        if (T.full) { draw(); return; }        // the note says why; what was typed stays in the field
        if (addDue) send("todo:addat:" + addDue + "|" + text); else send("todo:add:" + text);
        todoInput.value = ""; addDue = ""; addDraw();
    }
    todoAdd.addEventListener("click", addtodoItem);
    todoInput.addEventListener("keypress", function (event) { if (event.key === "Enter") addtodoItem(); });

    function startEdit(li, x) {
        var titleNode = Array.prototype.filter.call(li.childNodes, function (nd) { return nd.nodeType === Node.TEXT_NODE; })[0];
        if (!titleNode) return;
        editing = x.id; li.classList.add("edit");
        var input = document.createElement("input"); input.type = "text"; input.className = "edit-input"; input.maxLength = MAX_TEXT; input.value = x.text; input.setAttribute("aria-label", _t("Edit the task"));
        li.replaceChild(input, titleNode);
        var ended = false, picking = false, cal = li.querySelector(".tododuebtn");
        function end(save) {
            if (ended) return; ended = true;
            var text = input.value.trim();
            editing = null; quietUntil = Date.now() + 400;   // the tap that ended the edit must not also tick the row
            if (save && text !== "" && text !== x.text) { x.text = text.slice(0, MAX_TEXT); wish("edit", x.id, text); }   // shown at once; the browser's answer is what stays
            drawn = ""; draw();
        }
        input.addEventListener("blur", function (e) { if (!picking && !(cal && e.relatedTarget === cal)) end(true); });
        if (cal) {
            cal.addEventListener("pointerdown", function (e) { e.preventDefault(); });   // the field keeps the focus, so the edit stays open
            cal.addEventListener("blur", function (e) { if (!picking && e.relatedTarget !== input) end(true); });
            cal.addEventListener("keydown", function (e) { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); e.stopPropagation(); cal.onclick(); } });
            cal.onclick = function () {
                picking = true;
                Due.ask({ value: x.due, done: function (v) {
                    if (v === x.due) return;
                    x.due = v; wish("due", x.id, v);   // shown at once; the browser's answer is what stays
                    var old = li.querySelector(".tododue"), l = Due.line(v, new Date(), x.done); if (old) li.removeChild(old);
                    li.classList.toggle("hasdue", !!l); if (l) li.insertBefore(dueLine(l), input.nextSibling);
                }, closed: function () { picking = false; if (!ended) input.focus(); } });
            };
        }
        input.addEventListener("keydown", function (e) { if (e.key === "Enter") { e.preventDefault(); end(true); } else if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); end(false); } });
        input.focus();
    }
    function move(id, by) {
        var ids = T.items.map(function (x) { return x.id; }), i = ids.indexOf(id), j = i + by;
        if (i < 0 || j < 0 || j >= ids.length) return;
        var x = T.items[i]; T.items[i] = T.items[j]; T.items[j] = x;       // shown at once; the browser's answer is what stays
        send("todo:order:" + T.items.map(function (y) { return y.id; }).join(","));
        drawn = ""; draw();
        var again = todoulList.querySelector('li[data-todoitem="' + id + '"] .' + (by < 0 ? "todoupbtn" : "tododownbtn")); if (again) try { again.focus(); } catch (e) { /* not focusable */ }
    }
    function press(target) {
        if (!T || !T.available || !target || !target.closest) return;
        var li = target.closest("li"); if (!li || li.parentNode !== todoulList) return;
        var x = find(li.getAttribute("data-todoitem")); if (!x) return;
        if (target.tagName === "INPUT" || target.classList.contains("tododuebtn")) return;   // the deadline button has its own handler
        if (target.classList.contains("tododue")) target = li;
        if (target.getAttribute("aria-disabled") === "true") return;
        if (target === li) { if (Date.now() < quietUntil || editing) return; wish("done", x.id, x.done ? 0 : 1); }
        else if (target.classList.contains("todoremovebtn")) wish("del", x.id);
        else if (target.classList.contains("todopinbtn")) wish("pin", x.id, x.pinned ? 0 : 1);
        else if (target.classList.contains("todoeditbtn")) { if (editing === x.id) { var inp = li.querySelector(".edit-input"); if (inp) inp.blur(); } else if (!editing) startEdit(li, x); }
        else if (target.classList.contains("todoupbtn")) move(x.id, -1);
        else if (target.classList.contains("tododownbtn")) move(x.id, 1);
    }
    todoulList.addEventListener("click", function (event) { press(event.target); });
    todoulList.addEventListener("keydown", function (event) {
        if ((event.key === "Enter" || event.key === " ") && event.target.tagName !== "INPUT") { event.preventDefault(); press(event.target); }
    });
    undoBtn.addEventListener("click", function () { send("todo:undo"); });
    clearBtn.addEventListener("click", function () { send("todo:clear"); });
    sortBtn.addEventListener("click", function () { sorting = !sorting; draw(); });

    // Toggle menu and tooltip visibility (the stand-alone bubble of the upstream page; inside Mack's panel shell the shell opens it)
    if (todoListCont) todoListCont.addEventListener("click", function () {
        var isMenuVisible = todoContainer.style.display === "grid";
        todoContainer.style.display = isMenuVisible ? "none" : "grid";
        if (!isMenuVisible) {
            todoContainer.style.animation = "panelScaleIn 200ms cubic-bezier(0.4, 0, 0.2, 1) forwards";
            todoListCont.classList.add("menu-open"); // Hide tooltip
            todoInput.focus(); // Auto focus on input box
        } else {
            todoListCont.classList.remove("menu-open"); // Restore tooltip
        }
    });

    // Close menu when clicking outside
    document.addEventListener("click", function (event) {
        var isClickInside = todoContainer.contains(event.target) || (todoListCont && todoListCont.contains(event.target)) || !document.contains(event.target);   // a row redrawn under the tap is still "inside"
        if (!isClickInside && todoContainer.style.display === "grid") {
            todoContainer.style.display = "none"; // Hide menu
            if (todoListCont) todoListCont.classList.remove("menu-open"); // Restore tooltip
        }
        event.stopPropagation();
    });

    // a page left open: the due words follow the clock and the calendar
    function tick() { if (T) draw(); }
    setInterval(tick, 20000); document.addEventListener("visibilitychange", tick);

    window.mdxTodoState = apply;   // the one way in (the browser's messages land here; also used by the render harness)
})();

// ----------------------- To Do List Toggle -----------------------------
document.addEventListener("DOMContentLoaded", function () {
    const todoListCont = document.getElementById("todoListCont");
    const todoListCheckbox = document.getElementById("todoListCheckbox");

    todoListCheckbox.addEventListener("change", function () {
        saveCheckboxState("todoListCheckboxState", todoListCheckbox);
        if (todoListCheckbox.checked) {
            todoListCont.style.display = "flex";
            saveDisplayStatus("todoListDisplayStatus", "flex");
        } else {
            todoListCont.style.display = "none";
            saveDisplayStatus("todoListDisplayStatus", "none");
        }
    });

    loadCheckboxState("todoListCheckboxState", todoListCheckbox);
    loadDisplayStatus("todoListDisplayStatus", todoListCont);
});
