# Barcode scanning

## Product workflows

- In **Produk → Tambah/Edit**, enter a barcode manually or use **Scan** to read it with the device camera.
- In **Kasir**, tap **Scan barcode**. A known barcode adds one unit of that product to the current cart and uses the existing stock checks.
- A barcode that is not registered in the selected catalog is not guessed or fetched from a public product database. Register the product and its barcode first.
- Manual entry remains available if camera permission is denied or the device has no camera.

## Supported formats

EAN-13, EAN-8, UPC-A, UPC-E, Code 128, Code 39, and ITF.

## Data and privacy

The barcode is stored separately from SKU as an optional unique product identifier. The Room migration adds the new nullable field and unique index without changing existing products. Product barcode values are included in backup format version 4; versions 2 and 3 remain restorable and produce a null barcode for older products.

Camera frames are processed locally by CameraX and the ZXing core decoder. The feature does not add Firebase/GMS scanning SDKs, a network barcode lookup, backend, remote catalogue, analytics, or telemetry. Camera permission is requested only when the scanner is opened.
