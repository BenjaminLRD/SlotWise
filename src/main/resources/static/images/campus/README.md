# Campus photographs

Drop the university photographs here (WebP or JPEG; if JPEG, change the extensions in the stylesheet; quality about 80, long edge 1800-2400 px). The stylesheet already
references these four names:

| File | Photograph | Used for |
| --- | --- | --- |
| `campus-dusk.webp` | red building at dusk with the glass cut-out and bamboo leaves | landing hero, registration side panel |
| `campus-facade.webp` | night close-up of the louvred red facade | sign-in side panel |
| `campus-courtyard.webp` | pergola, concrete columns and reflecting pool | dashboard banner |
| `campus-aerial.webp` | daytime aerial view of the campus | landing "built for campuses" band |

Photos are shown with `background-size: cover` (cropped, never stretched) under a dark gradient overlay and at reduced
opacity, so text stays readable. If a file is missing the page simply shows the gradient. To use WebP instead, change
the four extensions in `static/css/slotwise.css` (section 9).
