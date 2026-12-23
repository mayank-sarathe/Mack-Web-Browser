/*
 * Material You NewTab
 * Copyright (c) 2023-2025 XengShi
 * Licensed under the GNU General Public License v3.0 (GPL-3.0)
 * You should have received a copy of the GNU General Public License along with this program.
 * If not, see <https://www.gnu.org/licenses/>.
 */

// ---------------------------- Search Suggestions ----------------------------

let lastInteractionBy = null;
let originalSearchText = ""; // Store the original search text
const resultBox = document.getElementById("resultBox");

// Show the result box
function showResultBox() {
    resultBox.classList.add("show");
    resultBox.style.display = "block";
}

// Hide the result box
function hideResultBox() {
    resultBox.classList.remove("show");
    //resultBox.style.display = "none";
}

showResultBox();
hideResultBox();

searchInput.addEventListener("input", async function () {
    {
        const query = this.value;

        // Store original text when user starts typing
        originalSearchText = query;

        if (query.length > 0) {
            try {
                // Fetch autocomplete suggestions
                const suggestions = await getAutocompleteSuggestions(query);

                if (suggestions === "") {
                    hideResultBox();
                } else {
                    // Clear the result box
                    resultBox.innerHTML = "";

                    // Add suggestions to the result box
                    suggestions.forEach((suggestion, index) => {
                        const resultItem = document.createElement("div");
                        resultItem.classList.add("resultItem");
                        resultItem.textContent = suggestion;
                        resultItem.setAttribute("data-index", index);

                        resultItem.onclick = () => {
                            performSearch(suggestion);
                        };

                        resultItem.addEventListener("mouseenter", () => {
                            // Remove existing highlight
                            const currentlyActive = resultBox.querySelector(".active");
                            if (currentlyActive) currentlyActive.classList.remove("active");

                            // Mark this as active
                            resultItem.classList.add("active");
                            lastInteractionBy = "mouse";
                        });

                        resultBox.appendChild(resultItem);
                    });

                    // Check if the dropdown of search shortcut is open
                    const dropdown = document.querySelector(".dropdown-content");

                    if (dropdown.style.display === "block") {
                        dropdown.style.display = "none";
                    }
                    showResultBox();
                }
            } catch (error) {
                // Handle the error (if needed)
            }
        } else {
            hideResultBox();
        }
    }
});

searchInput.addEventListener("keydown", function (e) {
    const activeItem = resultBox.querySelector(".active");
    let currentIndex = activeItem ? parseInt(activeItem.getAttribute("data-index")) : -1;

    if (resultBox.children.length > 0 && resultBox.classList.contains("show")) {
        if (e.key === "ArrowDown" || e.key === "ArrowUp") {
            e.preventDefault();
            lastInteractionBy = "keyboard";

            if (activeItem) {
                activeItem.classList.remove("active");
            }

            // Calculate new index based on direction
            if (e.key === "ArrowDown") {
                currentIndex = (currentIndex + 1) % resultBox.children.length;
            } else { // ArrowUp
                currentIndex = (currentIndex - 1 + resultBox.children.length) % resultBox.children.length;
            }

            resultBox.children[currentIndex].classList.add("active");

            // Ensure the active item is visible within the result box
            const activeElement = resultBox.children[currentIndex];
            activeElement.scrollIntoView({ behavior: "smooth", block: "nearest" });

            // Auto-complete the search input with selected suggestion
            const suggestionText = activeElement.textContent;
            this.value = suggestionText;

        } else if ((e.key === "ArrowRight" || e.key === "Tab") && activeItem && lastInteractionBy === "mouse") {
            // Check if cursor is at end
            const cursorAtEnd = this.selectionStart === this.value.length;

            if (cursorAtEnd) {
                e.preventDefault();
                const suggestionText = activeItem.textContent;
                this.value = suggestionText;
            }

        } else if (e.key === "Enter") {
            e.preventDefault();
            if (activeItem) {
                // Selected suggestion + Enter = search
                activeItem.click();

            } else {
                // No selection, search with current input value
                performSearch(this.value);
            }

        } else if (e.key === "Escape") {
            e.preventDefault();
            // Restore original search text
            this.value = originalSearchText;
            // Remove any active highlights
            if (activeItem) {
                activeItem.classList.remove("active");
            }
        }
    } else if (e.key === "Enter") {
        // No suggestions available, search with current input
        e.preventDefault();
        performSearch(this.value);
    }
});

// Suggestions come from the browser (my-shim.js), and only when its own "Search suggestions" switch in Settings is on.
async function getAutocompleteSuggestions(query) {
    if (!window.mackdexSuggest) return [];
    return window.mackdexSuggest(query);
}

// Hide results when clicking outside
document.addEventListener("click", function (event) {
    if (!searchbar.contains(event.target)) {
        hideResultBox();
    }
});
