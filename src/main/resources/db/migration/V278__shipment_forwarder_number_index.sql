-- Track Shipment, Bulk Tracking and the shipment list search now also find a shipment by the co-loader's forwarder number.
CREATE INDEX idx_shipments_forwarder_number ON shipments (forwarder_number);
