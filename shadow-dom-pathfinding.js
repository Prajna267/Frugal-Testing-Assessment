

(() => {
    const capturedRoots = new WeakMap();

    // Capture closed Shadow DOM roots when they are created.
    const originalAttachShadow = Element.prototype.attachShadow;

    Element.prototype.attachShadow = function (options) {
        const root = originalAttachShadow.call(this, options);
        capturedRoots.set(this, root);
        return root;
    };

    function findAccessibleElement(root, target) {
        for (const element of root.querySelectorAll("*")) {
            const role = element.getAttribute("role");
            const label = element.getAttribute("aria-label");

            if (
                target.role === role &&
                target.label === label
            ) {
                return element;
            }

            const nestedRoot =
                element.shadowRoot || capturedRoots.get(element);

            if (nestedRoot) {
                const result = findAccessibleElement(nestedRoot, target);
                if (result) return result;
            }
        }

        return null;
    }

    // Wait until the demo components are registered.
    Promise.all([
        customElements.whenDefined("inner-component"),
        customElements.whenDefined("outer-component")
    ]).then(() => {
        const result = findAccessibleElement(document, {
            role: "checkbox",
            label: "Accept Terms"
        });

        console.log(
            result
                ? "PASS: Accessibility element found inside nested Shadow DOM!"
                : "FAIL: Element not found."
        );

        console.log("Found element:", result);
    });
})();
